package it.gov.pagopa.apiconfig.core.bintable.infra;

import com.microsoft.azure.storage.CloudStorageAccount;
import com.microsoft.azure.storage.StorageException;
import com.microsoft.azure.storage.table.CloudTable;
import com.microsoft.azure.storage.table.DynamicTableEntity;
import com.microsoft.azure.storage.table.EntityProperty;
import com.microsoft.azure.storage.table.TableBatchOperation;
import com.microsoft.azure.storage.table.TableQuery;
import it.gov.pagopa.apiconfig.core.bintable.domain.Rows;
import it.gov.pagopa.apiconfig.core.bintable.port.BinTableStore;
import it.gov.pagopa.apiconfig.core.bintable.port.StoredRow;
import it.gov.pagopa.apiconfig.core.bintable.port.TableOperation;
import it.gov.pagopa.apiconfig.core.exception.AppError;
import it.gov.pagopa.apiconfig.core.exception.AppException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Reads and writes the BIN table of this environment with the Azure storage SDK already used for
 * the ICA table. Entities are always strings: a null is written as {@code ""}, because
 * afm-calculator fails on a null property.
 */
@Slf4j
@Component
public class AzureBinTableStore implements BinTableStore {

  /** Azure allows at most 100 operations in one batch. */
  private static final int MAX_BATCH_SIZE = 100;

  private final BinTableProperties properties;

  public AzureBinTableStore(BinTableProperties properties) {
    this.properties = properties;
  }

  // ---- read ---------------------------------------------------------------------------------

  @Override
  public List<StoredRow> readStoredRows() {
    BinTableEnvironment environment = environment();
    try {
      List<StoredRow> rows = new ArrayList<>();
      for (DynamicTableEntity entity : table(environment).execute(TableQuery.from(DynamicTableEntity.class))) {
        rows.add(new StoredRow(toRow(entity), entity.getEtag()));
      }
      rows.sort(Comparator.comparing(StoredRow::values, Rows.KEY_ORDER));
      return rows;
    } catch (Exception e) {
      // Only the exception type: the SDK message may carry endpoint details, never log secrets.
      log.error("Cannot read the BIN table of {}: {}", environment, e.getClass().getSimpleName());
      throw new AppException(AppError.AZURE_STORAGE_ERROR);
    }
  }

  /** Strings only; null values are dropped, missing properties are NOT filled in. */
  private static Map<String, String> toRow(DynamicTableEntity entity) {
    Map<String, String> row = new LinkedHashMap<>();
    row.put("PartitionKey", entity.getPartitionKey() == null ? "" : entity.getPartitionKey());
    row.put("RowKey", entity.getRowKey() == null ? "" : entity.getRowKey());
    for (Map.Entry<String, EntityProperty> property : entity.getProperties().entrySet()) {
      EntityProperty value = property.getValue();
      if (value != null && !value.getIsNull()) {
        row.put(property.getKey(), value.getValueAsString());
      }
    }
    return row;
  }

  // ---- write --------------------------------------------------------------------------------

  @Override
  public List<OperationResult> apply(List<TableOperation> operations) {
    BinTableEnvironment environment = environment();
    CloudTable table = table(environment);
    OperationResult[] results = new OperationResult[operations.size()];

    // A batch only works inside one PartitionKey: group, keep the order inside the group, cut at 100.
    Map<String, List<Integer>> byPartition = new LinkedHashMap<>();
    for (int i = 0; i < operations.size(); i++) {
      byPartition.computeIfAbsent(operations.get(i).partitionKey(), k -> new ArrayList<>()).add(i);
    }
    for (List<Integer> indexes : byPartition.values()) {
      for (int from = 0; from < indexes.size(); from += MAX_BATCH_SIZE) {
        List<Integer> chunk = indexes.subList(from, Math.min(from + MAX_BATCH_SIZE, indexes.size()));
        String error = runBatch(table, operations, chunk);
        for (int index : chunk) {
          results[index] = new OperationResult(operations.get(index), error == null, error);
        }
      }
    }
    return List.of(results);
  }

  /** @return {@code null} when the batch was applied, otherwise a short description of the failure */
  private String runBatch(CloudTable table, List<TableOperation> operations, List<Integer> chunk) {
    try {
      TableBatchOperation batch = new TableBatchOperation();
      for (int index : chunk) {
        batch.add(toAzure(operations.get(index)));
      }
      table.execute(batch);
      return null;
    } catch (StorageException e) {
      // HTTP status and error code only, never the message (it may carry endpoint details).
      log.error("BIN table batch failed: HTTP {} {}", e.getHttpStatusCode(), e.getErrorCode());
      return "Azure answered HTTP " + e.getHttpStatusCode() + " " + e.getErrorCode();
    } catch (Exception e) {
      log.error("BIN table batch failed: {}", e.getClass().getSimpleName());
      return "Write failed: " + e.getClass().getSimpleName();
    }
  }

  private static com.microsoft.azure.storage.table.TableOperation toAzure(TableOperation operation) {
    if (operation instanceof TableOperation.Insert insert) {
      return com.microsoft.azure.storage.table.TableOperation.insert(entityOf(insert.entity(), null));
    }
    if (operation instanceof TableOperation.Replace replace) {
      return com.microsoft.azure.storage.table.TableOperation.replace(entityOf(replace.entity(), replace.etag()));
    }
    if (operation instanceof TableOperation.Upsert upsert) {
      return com.microsoft.azure.storage.table.TableOperation.insertOrReplace(entityOf(upsert.entity(), null));
    }
    if (operation instanceof TableOperation.Merge merge) {
      DynamicTableEntity entity = new DynamicTableEntity(merge.partitionKey(), merge.rowKey());
      entity.setProperties(propertiesOf(merge.properties()));
      entity.setEtag(merge.etag());
      return com.microsoft.azure.storage.table.TableOperation.merge(entity);
    }
    TableOperation.Delete delete = (TableOperation.Delete) operation;
    DynamicTableEntity entity = new DynamicTableEntity(delete.partitionKey(), delete.rowKey());
    entity.setEtag(delete.etag());
    return com.microsoft.azure.storage.table.TableOperation.delete(entity);
  }

  private static DynamicTableEntity entityOf(Map<String, String> values, String etag) {
    Map<String, String> properties = new LinkedHashMap<>(values);
    DynamicTableEntity entity =
        new DynamicTableEntity(properties.remove("PartitionKey"), properties.remove("RowKey"));
    entity.setProperties(propertiesOf(properties));
    if (etag != null) {
      entity.setEtag(etag);
    }
    return entity;
  }

  /** Every property is a string, never null. */
  private static HashMap<String, EntityProperty> propertiesOf(Map<String, String> values) {
    HashMap<String, EntityProperty> properties = new HashMap<>();
    values.forEach((name, value) -> properties.put(name, new EntityProperty(value == null ? "" : value)));
    return properties;
  }

  // ---- connection ---------------------------------------------------------------------------

  private BinTableEnvironment environment() {
    return properties.environment().orElseThrow(() -> new AppException(AppError.BIN_TABLE_NOT_CONFIGURED));
  }

  private CloudTable table(BinTableEnvironment environment) {
    if (!properties.isConfigured()) {
      throw new AppException(AppError.BIN_TABLE_NOT_CONFIGURED);
    }
    try {
      return CloudStorageAccount.parse(properties.connectionString())
          .createCloudTableClient()
          .getTableReference(environment.tableName());
    } catch (Exception e) {
      log.error("Cannot open the BIN table of {}: {}", environment, e.getClass().getSimpleName());
      throw new AppException(AppError.AZURE_STORAGE_ERROR);
    }
  }
}
