package it.gov.pagopa.apiconfig.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.gov.pagopa.apiconfig.core.bintable.domain.BackupOperation;
import it.gov.pagopa.apiconfig.core.bintable.domain.SnapshotFingerprint;
import it.gov.pagopa.apiconfig.core.bintable.fake.InMemoryBackupStore;
import it.gov.pagopa.apiconfig.core.bintable.fake.InMemoryBinTableStore;
import it.gov.pagopa.apiconfig.core.bintable.infra.BinTableProperties;
import it.gov.pagopa.apiconfig.core.bintable.port.TableOperation;
import it.gov.pagopa.apiconfig.core.exception.AppException;
import it.gov.pagopa.apiconfig.core.model.bintable.ApplyResult;
import it.gov.pagopa.apiconfig.core.model.bintable.RestoreAnalysis;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class BinTableWriteServiceRestoreTest {

  private List<String> events;
  private InMemoryBinTableStore table;
  private InMemoryBackupStore backups;
  private BinTableBackupService backupService;
  private BinTableWriteService service;
  private String backupName; // backup of the table "as it was": 402360 and 510000

  /** A clock that moves one second at every reading: two backups of one operation never share a name. */
  private static final class TickingClock extends Clock {
    private Instant now;

    TickingClock(Instant start) {
      this.now = start;
    }

    @Override
    public ZoneOffset getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(java.time.ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      Instant current = now;
      now = now.plusSeconds(1);
      return current;
    }
  }

  private static Map<String, String> tableRow(String bin, String abi) {
    return Map.of(
        "PartitionKey", bin, "RowKey", bin, "ABI", abi, "ISSUER_ID", abi, "CIRCUIT", "VISA",
        "LOW_RANGE", bin + "0".repeat(19 - bin.length()), "HIGH_RANGE", bin + "9".repeat(19 - bin.length()),
        "PRODUCT_CATEGORY", "D", "PRODUCT_TYPE", "", "PRODUCT_CODE", "");
  }

  @BeforeEach
  void setUp() {
    events = new ArrayList<>();
    table = new InMemoryBinTableStore(events).with(List.of(tableRow("402360", "07601"), tableRow("510000", "03069")));
    backups = new InMemoryBackupStore(events);
    BinTableProperties properties = new BinTableProperties("uat", "AccountName=pagopauafm;AccountKey=NOT-A-REAL-KEY");
    backupService =
        new BinTableBackupService(
            properties, table, backups, new TickingClock(Instant.parse("2026-12-09T10:14:51Z")));
    service =
        new BinTableWriteService(
            new BinTableService(properties, table), table, new ApplyRunner(table, backupService), backupService);
    backupName = backupService.create(BackupOperation.MANUAL, "good state", "").blobName();
    events.clear();
  }

  /** The table drifts away from the backup: one row changed, one removed, one added. */
  private void driftTheTable() {
    table.apply(
        List.of(
            new TableOperation.Upsert(tableRow("402360", "99999")),
            new TableOperation.Upsert(tableRow("777777", "11111"))));
    table.apply(List.of(new TableOperation.Delete("510000", "510000", table.readStoredRows().get(1).etag())));
    events.clear();
  }

  private String fingerprint() {
    return SnapshotFingerprint.fingerprint(table.rows());
  }

  // ---- analyze ------------------------------------------------------------------------------

  @Test
  void restoreAnalyzeReturnsTheCountsTheRowsAndTheNote() {
    driftTheTable();

    RestoreAnalysis analysis = service.analyzeRestore(backupName);

    assertTrue(analysis.isAccepted());
    assertEquals(1, analysis.getToInsert().size()); // 510000
    assertEquals(1, analysis.getToReplace().size()); // 402360
    assertEquals(1, analysis.getToDelete().size()); // 777777
    assertEquals(0, analysis.getUnchanged());
    assertEquals(fingerprint(), analysis.getFingerprint());
    assertEquals("good state", analysis.getBackup().getLabel());
    assertTrue(analysis.getNote().contains("BEFORE"));
    assertTrue(events.isEmpty()); // nothing written
  }

  @Test
  void restoreAnalyzeOfAMissingBackupIs404() {
    AppException error = assertThrows(AppException.class, () -> service.analyzeRestore("20250101T000000Z_add.csv"));

    assertEquals(HttpStatus.NOT_FOUND, error.getHttpStatus());
  }

  @Test
  void restoreAnalyzeOfACorruptedBackupIs422() {
    backups.blobs.put(backupName, "PartitionKey,RowKey\nx,x\n".getBytes());

    AppException error = assertThrows(AppException.class, () -> service.analyzeRestore(backupName));

    assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, error.getHttpStatus());
    assertTrue(error.getMessage().contains("RST-E02"));
  }

  // ---- apply --------------------------------------------------------------------------------

  @Test
  void restoreBringsTheTableBackToTheBackupState() {
    List<Map<String, String>> expected = table.rows();
    driftTheTable();

    ApplyResult result = service.applyRestore(backupName, fingerprint(), "undo");

    assertTrue(result.isCompleted());
    assertEquals(expected, table.rows());
  }

  @Test
  void restoreTakesAPreRestoreBackupOfTheCurrentStateFirst() {
    driftTheTable();
    String before = fingerprint();

    ApplyResult result = service.applyRestore(backupName, before, "undo");

    assertEquals("pre-restore", result.getBackup().getOperation());
    assertEquals("", result.getBackup().getSourceFile());
    assertEquals(before, backups.metadata.get(result.getBackup().getBlobName()).get("sha256"));
    assertTrue(events.get(0).startsWith("backup "));
  }

  @Test
  void restoreKeepsTheTableNonEmptyUntilTheEnd() {
    driftTheTable();

    service.applyRestore(backupName, fingerprint(), "");

    int lastUpsert = -1;
    int firstDelete = Integer.MAX_VALUE;
    for (int i = 0; i < events.size(); i++) {
      if (events.get(i).startsWith("write Upsert")) {
        lastUpsert = i;
      }
      if (events.get(i).startsWith("write Delete")) {
        firstDelete = Math.min(firstDelete, i);
      }
    }
    assertTrue(lastUpsert >= 0 && firstDelete != Integer.MAX_VALUE);
    assertTrue(lastUpsert < firstDelete);
  }

  @Test
  void restoreWithNothingToDoTakesNoBackup() {
    ApplyResult result = service.applyRestore(backupName, fingerprint(), "");

    assertFalse(result.isApplied());
    assertTrue(events.isEmpty());
  }

  @Test
  void aRestoreCanBeRunAgainAfterAnInterruption() {
    List<Map<String, String>> expected = table.rows();
    driftTheTable();
    table.failOn("510000");

    ApplyResult interrupted = service.applyRestore(backupName, fingerprint(), "");

    assertFalse(interrupted.isCompleted());
    assertEquals(1, interrupted.getFailed());
    assertTrue(interrupted.getNotAttempted() > 0); // the deletes were skipped: the table was not emptied

    table.stopFailing();
    ApplyResult again = service.applyRestore(backupName, fingerprint(), "");

    assertTrue(again.isCompleted());
    assertEquals(expected, table.rows());
  }

  @Test
  void restoreRejectsABackupWithARangeAboveLongMax() {
    table.apply(
        List.of(
            new TableOperation.Upsert(
                Map.of(
                    "PartitionKey", "999999", "RowKey", "999999", "ABI", "1",
                    "LOW_RANGE", "9999990000000000000", "HIGH_RANGE", "9999999999999999999"))));
    String hugeBackup = backupService.create(BackupOperation.ADD, "", "").blobName();
    driftTheTable();

    AppException error =
        assertThrows(AppException.class, () -> service.applyRestore(hugeBackup, fingerprint(), ""));

    assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, error.getHttpStatus());
    assertTrue(error.getMessage().contains("RST-E04"));
    assertTrue(events.isEmpty());
  }

  @Test
  void restoreWithAStaleFingerprintIs409() {
    driftTheTable();
    String stale = fingerprint();
    table.apply(List.of(new TableOperation.Upsert(tableRow("888888", "2"))));
    events.clear();

    AppException error = assertThrows(AppException.class, () -> service.applyRestore(backupName, stale, ""));

    assertEquals(HttpStatus.CONFLICT, error.getHttpStatus());
    assertTrue(events.isEmpty());
  }
}
