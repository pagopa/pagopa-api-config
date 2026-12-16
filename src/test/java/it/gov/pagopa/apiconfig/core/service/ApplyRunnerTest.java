package it.gov.pagopa.apiconfig.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import it.gov.pagopa.apiconfig.core.bintable.domain.BackupOperation;
import it.gov.pagopa.apiconfig.core.bintable.domain.Finding;
import it.gov.pagopa.apiconfig.core.bintable.domain.SnapshotFingerprint;
import it.gov.pagopa.apiconfig.core.bintable.fake.InMemoryBackupStore;
import it.gov.pagopa.apiconfig.core.bintable.fake.InMemoryBinTableStore;
import it.gov.pagopa.apiconfig.core.bintable.infra.BinTableProperties;
import it.gov.pagopa.apiconfig.core.bintable.port.StoredRow;
import it.gov.pagopa.apiconfig.core.bintable.port.TableOperation;
import it.gov.pagopa.apiconfig.core.exception.AppException;
import it.gov.pagopa.apiconfig.core.model.bintable.ApplyResult;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;

class ApplyRunnerTest {

  private List<String> events;
  private InMemoryBinTableStore table;
  private InMemoryBackupStore backups;
  private ApplyRunner runner;

  private static Map<String, String> row(String bin, String abi) {
    return Map.of(
        "PartitionKey", bin, "RowKey", bin, "ABI", abi, "ISSUER_ID", abi, "CIRCUIT", "VISA",
        "LOW_RANGE", bin + "0".repeat(19 - bin.length()), "HIGH_RANGE", bin + "9".repeat(19 - bin.length()),
        "PRODUCT_CATEGORY", "D", "PRODUCT_TYPE", "", "PRODUCT_CODE", "");
  }

  @BeforeEach
  void setUp() {
    events = new ArrayList<>();
    table = new InMemoryBinTableStore(events).with(List.of(row("402360", "07601")));
    backups = new InMemoryBackupStore(events);
    events.clear();
    BinTableProperties properties =
        new BinTableProperties("uat", "AccountName=pagopauafm;AccountKey=NOT-A-REAL-KEY");
    BinTableBackupService backupService =
        new BinTableBackupService(
            properties, table, backups, Clock.fixed(Instant.parse("2026-12-09T10:14:51Z"), ZoneOffset.UTC));
    runner = new ApplyRunner(table, backupService);
  }

  private String fingerprint() {
    return SnapshotFingerprint.fingerprint(table.rows());
  }

  private static Function<List<StoredRow>, ApplyRunner.WritePlan> insertOf(String bin) {
    return rows ->
        new ApplyRunner.WritePlan(
            List.of(), List.of(new TableOperation.Insert(row(bin, "03069"))), false, List.of(), false);
  }

  private ApplyResult run(Function<List<StoredRow>, ApplyRunner.WritePlan> planner) {
    return runner.run(fingerprint(), BackupOperation.ADD, "label", "psp.xlsx", planner, rows -> true);
  }

  @Test
  void aStaleFingerprintIs409AndWritesNothing() {
    String stale = fingerprint();
    table.apply(List.of(new TableOperation.Upsert(row("999999", "1")))); // somebody changes the table
    events.clear();

    AppException error =
        assertThrows(
            AppException.class,
            () -> runner.run(stale, BackupOperation.ADD, "", "", insertOf("510000"), rows -> true));

    assertEquals(HttpStatus.CONFLICT, error.getHttpStatus());
    assertTrue(events.isEmpty());
  }

  @Test
  void aPlanWithBlockingErrorsIs422AndWritesNothing() {
    Finding blocking = new Finding(Finding.Level.ERROR, 2, "bad", "ADD-E08");

    AppException error =
        assertThrows(
            AppException.class,
            () ->
                run(rows -> new ApplyRunner.WritePlan(List.of(), List.of(), false, List.of(blocking), true)));

    assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, error.getHttpStatus());
    assertTrue(error.getMessage().contains("ADD-E08"));
    assertTrue(events.isEmpty());
  }

  @Test
  void aPlanWithNothingToDoTakesNoBackup() {
    ApplyResult result = run(rows -> new ApplyRunner.WritePlan(List.of(), List.of(), false, List.of(), false));

    assertFalse(result.isApplied());
    assertTrue(result.isCompleted());
    assertNull(result.getBackup());
    assertTrue(events.isEmpty());
  }

  @Test
  void aFailingBackupStopsBeforeTheFirstWrite() {
    backups.failNextUpload();

    assertThrows(AppException.class, () -> run(insertOf("510000")));

    assertEquals(1, table.rows().size());
    assertTrue(events.isEmpty());
  }

  @Test
  void theBackupIsStoredBeforeTheFirstWriteAndTheResultIsVerified() {
    ApplyResult result = run(insertOf("510000"));

    assertTrue(events.get(0).startsWith("backup "));
    assertTrue(events.get(1).startsWith("write Insert 510000"));
    assertTrue(result.isApplied());
    assertTrue(result.isCompleted());
    assertTrue(result.isVerified());
    assertEquals(1, result.getWritten());
    assertEquals("add", result.getBackup().getOperation());
    assertEquals("psp.xlsx", result.getBackup().getSourceFile());
    assertEquals(2, table.rows().size());
  }

  @Test
  void theBackupHoldsTheTableAsItWasBeforeTheWrites() {
    ApplyResult result = run(insertOf("510000"));

    byte[] csv = backups.blobs.get(result.getBackup().getBlobName());
    assertEquals(SnapshotFingerprint.sha256(csv), backups.metadata.get(result.getBackup().getBlobName()).get("sha256"));
    assertEquals(1, result.getBackup().getRowCount());
  }

  @Test
  void aWriteThatFailsHalfwayIsReportedWithTheBackupName() {
    table.failOn("510000");
    List<TableOperation> writes =
        List.of(new TableOperation.Insert(row("510000", "1")), new TableOperation.Insert(row("535500", "2")));

    ApplyResult result =
        run(rows -> new ApplyRunner.WritePlan(List.of(), writes, false, List.of(), false));

    assertFalse(result.isCompleted());
    assertEquals(1, result.getWritten());
    assertEquals(1, result.getFailed());
    assertEquals("510000", result.getFailures().get(0).getPartitionKey());
    assertEquals("insert", result.getFailures().get(0).getOperation());
    assertTrue(result.getBackup().getBlobName().endsWith("_add.csv"));
  }

  @Test
  void aFailedDeleteStopsBeforeTheWritesWhenAskedTo() {
    table.failOn("402360");
    String etag = table.readStoredRows().get(0).etag();
    List<TableOperation> deletes = List.of(new TableOperation.Delete("402360", "402360", etag));
    List<TableOperation> writes = List.of(new TableOperation.Insert(row("510000", "1")));

    ApplyResult result =
        run(rows -> new ApplyRunner.WritePlan(deletes, writes, true, List.of(), false));

    assertFalse(result.isCompleted());
    assertEquals(1, result.getFailed());
    assertEquals(1, result.getNotAttempted());
    assertEquals(1, table.rows().size()); // nothing inserted
    assertTrue(events.stream().noneMatch(e -> e.startsWith("write Insert")));
  }

  @Test
  void whenTheVerificationFailsTheResultIsNotCompleted() {
    ApplyResult result =
        runner.run(fingerprint(), BackupOperation.ADD, "", "", insertOf("510000"), rows -> false);

    assertFalse(result.isVerified());
    assertFalse(result.isCompleted());
  }

  @Test
  void logsCarryCountsAndNeverRowValues() {
    Logger logger = (Logger) LoggerFactory.getLogger(ApplyRunner.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try {
      run(insertOf("510000"));
    } finally {
      logger.detachAppender(appender);
    }

    assertFalse(appender.list.isEmpty());
    appender.list.forEach(
        event -> {
          assertFalse(event.getFormattedMessage().contains("510000"));
          assertFalse(event.getFormattedMessage().contains("03069"));
        });
  }
}
