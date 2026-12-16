package it.gov.pagopa.apiconfig.core.bintable.port;

import java.util.List;
import java.util.Map;

/**
 * Read and write access to the BIN table. The read side ({@link BinTableReader}) is what phase 1
 * used; the write side exists only for the operations that take a backup first.
 */
public interface BinTableStore extends BinTableReader {

  /** What happened to one operation. {@code error} never carries secrets or endpoint details. */
  record OperationResult(TableOperation operation, boolean ok, String error) {}

  /** The whole table sorted by (PartitionKey, RowKey), each row with its ETag. */
  List<StoredRow> readStoredRows();

  /**
   * Runs the operations grouped by PartitionKey in chunks of at most 100 (the Azure batch limit),
   * order kept inside a partition. A chunk is all-or-nothing; a failed chunk does NOT stop the
   * others, every operation of it is reported with {@code ok=false}. The caller decides what a
   * failure means, so the writes are not atomic across BINs. Results come back in the order of the
   * operations given.
   */
  List<OperationResult> apply(List<TableOperation> operations);

  @Override
  default List<Map<String, String>> readSnapshot() {
    return readStoredRows().stream().map(StoredRow::values).toList();
  }
}
