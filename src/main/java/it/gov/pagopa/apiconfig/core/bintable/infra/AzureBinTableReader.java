package it.gov.pagopa.apiconfig.core.bintable.infra;

import com.microsoft.azure.storage.CloudStorageAccount;
import com.microsoft.azure.storage.table.CloudTable;
import com.microsoft.azure.storage.table.DynamicTableEntity;
import com.microsoft.azure.storage.table.EntityProperty;
import com.microsoft.azure.storage.table.TableQuery;
import it.gov.pagopa.apiconfig.core.bintable.domain.Rows;
import it.gov.pagopa.apiconfig.core.bintable.port.BinTableReader;
import it.gov.pagopa.apiconfig.core.exception.AppError;
import it.gov.pagopa.apiconfig.core.exception.AppException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** Reads the BIN table of this environment with the Azure storage SDK already used for the ICA table. */
@Slf4j
@Component
public class AzureBinTableReader implements BinTableReader {

  private final BinTableProperties properties;

  public AzureBinTableReader(BinTableProperties properties) {
    this.properties = properties;
  }

  @Override
  public List<Map<String, String>> readSnapshot() {
    BinTableEnvironment environment =
        properties.environment().orElseThrow(() -> new AppException(AppError.BIN_TABLE_NOT_CONFIGURED));
    try {
      CloudTable table =
          CloudStorageAccount.parse(properties.connectionString())
              .createCloudTableClient()
              .getTableReference(environment.tableName());
      List<Map<String, String>> rows = new ArrayList<>();
      for (DynamicTableEntity entity : table.execute(TableQuery.from(DynamicTableEntity.class))) {
        rows.add(toRow(entity));
      }
      rows.sort(Rows.KEY_ORDER);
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
}
