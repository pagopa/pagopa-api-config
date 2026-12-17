package it.gov.pagopa.apiconfig.core.bintable.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.gov.pagopa.apiconfig.core.bintable.port.BinTableStore.OperationResult;
import it.gov.pagopa.apiconfig.core.bintable.port.TableOperation;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import org.junit.jupiter.api.Test;

/** The fakes are test infrastructure: these tests pin the rules the other tests rely on. */
class InMemoryStoresTest {

  private static Map<String, String> row(String bin, String abi) {
    return Map.of("PartitionKey", bin, "RowKey", bin, "ABI", abi);
  }

  @Test
  void insertThenReadReturnsRowWithEtag() {
    InMemoryBinTableStore store = new InMemoryBinTableStore();

    List<OperationResult> results = store.apply(List.of(new TableOperation.Insert(row("1", "a"))));

    assertTrue(results.get(0).ok());
    assertEquals("a", store.readStoredRows().get(0).values().get("ABI"));
    assertFalse(store.readStoredRows().get(0).etag().isBlank());
  }

  @Test
  void replaceWithStaleEtagFails() {
    InMemoryBinTableStore store = new InMemoryBinTableStore().with(List.of(row("1", "a")));
    String etag = store.readStoredRows().get(0).etag();
    store.apply(List.of(new TableOperation.Upsert(row("1", "b")))); // somebody else changes it

    OperationResult result = store.apply(List.of(new TableOperation.Replace(row("1", "c"), etag))).get(0);

    assertFalse(result.ok());
    assertEquals("b", store.rows().get(0).get("ABI"));
  }

  @Test
  void deleteWithCurrentEtagRemovesTheRow() {
    InMemoryBinTableStore store = new InMemoryBinTableStore().with(List.of(row("1", "a")));
    String etag = store.readStoredRows().get(0).etag();

    assertTrue(store.apply(List.of(new TableOperation.Delete("1", "1", etag))).get(0).ok());
    assertTrue(store.rows().isEmpty());
  }

  @Test
  void mergeChangesOnlyTheGivenProperties() {
    InMemoryBinTableStore store =
        new InMemoryBinTableStore().with(List.of(Map.of("PartitionKey", "1", "RowKey", "1", "ABI", "a", "CIRCUIT", "VISA")));
    String etag = store.readStoredRows().get(0).etag();

    store.apply(List.of(new TableOperation.Merge("1", "1", Map.of("ABI", "b"), etag)));

    assertEquals("b", store.rows().get(0).get("ABI"));
    assertEquals("VISA", store.rows().get(0).get("CIRCUIT"));
  }

  @Test
  void insertOfAnExistingKeyFails() {
    InMemoryBinTableStore store = new InMemoryBinTableStore().with(List.of(row("1", "a")));

    assertFalse(store.apply(List.of(new TableOperation.Insert(row("1", "b")))).get(0).ok());
  }

  @Test
  void failedPartitionDoesNotStopOtherPartitions() {
    InMemoryBinTableStore store = new InMemoryBinTableStore();
    store.failOn("1");

    List<OperationResult> results =
        store.apply(List.of(new TableOperation.Insert(row("1", "a")), new TableOperation.Insert(row("2", "b"))));

    assertFalse(results.get(0).ok());
    assertTrue(results.get(1).ok());
    assertEquals(1, store.rows().size());
  }

  @Test
  void aChunkIsAllOrNothing() {
    InMemoryBinTableStore store = new InMemoryBinTableStore().with(List.of(row("1", "a")));
    // two operations on partition "1": the second one fails, so the first must not be applied
    store.apply(
        List.of(
            new TableOperation.Insert(Map.of("PartitionKey", "1", "RowKey", "x", "ABI", "n")),
            new TableOperation.Insert(row("1", "dup"))));

    assertEquals(1, store.rows().size());
  }

  @Test
  void batchesAreChunkedBy100PerPartition() {
    InMemoryBinTableStore store = new InMemoryBinTableStore();
    List<TableOperation> operations = new ArrayList<>();
    for (int i = 0; i < 250; i++) {
      operations.add(new TableOperation.Insert(Map.of("PartitionKey", "1", "RowKey", "r" + i)));
    }

    store.apply(operations);

    assertEquals(3, store.chunks);
    assertEquals(250, store.rows().size());
  }

  @Test
  void backupUploadRefusesAnExistingName() {
    InMemoryBackupStore backups = new InMemoryBackupStore();
    backups.upload("t/20261209T101451Z_add.csv", new byte[] {1}, Map.of());

    assertThrows(IllegalStateException.class, () -> backups.upload("t/20261209T101451Z_add.csv", new byte[] {2}, Map.of()));
  }

  @Test
  void backupListIgnoresForeignBlobsAndDownloadOfMissingFails() {
    InMemoryBackupStore backups = new InMemoryBackupStore();
    backups.upload("t/20261209T101451Z_add.csv", new byte[] {1}, Map.of("row_count", "7"));
    backups.upload("t/readme.txt", new byte[] {1}, Map.of());

    assertEquals(1, backups.list("t/").size());
    assertEquals(7, backups.list("t/").get(0).rowCount());
    assertThrows(NoSuchElementException.class, () -> backups.download("t/none.csv"));
  }

  @Test
  void backupDeleteRemovesTheBlobAndAnUnknownOneIsNotFound() {
    InMemoryBackupStore backups = new InMemoryBackupStore();
    backups.upload("t/20261201T080000Z_add.csv", new byte[] {1}, Map.of("operation", "add"));

    backups.delete("t/20261201T080000Z_add.csv");

    assertEquals(0, backups.list("t/").size());
    assertThrows(java.util.NoSuchElementException.class, () -> backups.delete("t/20261201T080000Z_add.csv"));
  }
}
