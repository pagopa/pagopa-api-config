package it.gov.pagopa.apiconfig.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.gov.pagopa.apiconfig.core.bintable.domain.SnapshotFingerprint;
import it.gov.pagopa.apiconfig.core.bintable.fake.InMemoryBackupStore;
import it.gov.pagopa.apiconfig.core.bintable.fake.InMemoryBinTableStore;
import it.gov.pagopa.apiconfig.core.bintable.infra.BinTableProperties;
import it.gov.pagopa.apiconfig.core.bintable.port.TableOperation;
import it.gov.pagopa.apiconfig.core.exception.AppException;
import it.gov.pagopa.apiconfig.core.model.bintable.ApplyResult;
import it.gov.pagopa.apiconfig.core.model.bintable.MigrateAnalysis;
import org.springframework.http.HttpStatus;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

class BinTableWriteServiceMigrateTest {

  private List<String> events;
  private InMemoryBinTableStore table;
  private InMemoryBackupStore backups;
  private BinTableWriteService service;

  private static Map<String, String> tableRow(String bin, String abi) {
    return Map.of(
        "PartitionKey", bin, "RowKey", bin, "ABI", abi, "ISSUER_ID", abi, "CIRCUIT", "VISA",
        "LOW_RANGE", bin + "0".repeat(19 - bin.length()), "HIGH_RANGE", bin + "9".repeat(19 - bin.length()),
        "PRODUCT_CATEGORY", "D", "PRODUCT_TYPE", "", "PRODUCT_CODE", "");
  }

  private static MockMultipartFile csv(String filename, String text) {
    return new MockMultipartFile("file", filename, "text/csv", text.getBytes(StandardCharsets.UTF_8));
  }

  @BeforeEach
  void setUp() {
    events = new ArrayList<>();
    table = new InMemoryBinTableStore(events).with(List.of(tableRow("402360", "07601"), tableRow("510000", "03069")));
    backups = new InMemoryBackupStore(events);
    events.clear();
    BinTableProperties properties = new BinTableProperties("uat", "AccountName=pagopauafm;AccountKey=NOT-A-REAL-KEY");
    BinTableBackupService backupService =
        new BinTableBackupService(
            properties, table, backups, Clock.fixed(Instant.parse("2026-12-09T10:14:51Z"), ZoneOffset.UTC));
    service =
        new BinTableWriteService(
            new BinTableService(properties, table), table, new ApplyRunner(table, backupService), backupService);
  }

  @Test
  void analyzeMigrateReturnsThePlanAndTheFingerprintAndWritesNothing() {
    MigrateAnalysis analysis =
        service.analyzeMigrate(csv("moves.csv", "BIN;ABI_FROM;ABI_TO\n402360;07601;08000\n999999;1;2\n"));

    assertTrue(analysis.isAccepted());
    assertEquals(SnapshotFingerprint.fingerprint(table.rows()), analysis.getFingerprint());
    assertEquals("08000", analysis.getUpdates().get(0).getAbiTo());
    assertEquals(1, analysis.getNotFound().size());
    assertEquals(1, analysis.getSummaryByCode().get("MIG-W01"));
    assertTrue(events.isEmpty());
  }

  @Test
  void analyzeMigrateOfABadCsvIsARejectedAnalysisNotAnHttpError() {
    MigrateAnalysis analysis = service.analyzeMigrate(csv("moves.csv", "BIN;ABI_FROM\n1;2\n"));

    assertFalse(analysis.isAccepted());
    assertEquals("MIG-E02", analysis.getErrors().get(0).getCode());
  }

  @Test
  void analyzeMigrateWithErrorsIsNotAccepted() {
    MigrateAnalysis analysis = service.analyzeMigrate(csv("moves.csv", "BIN;ABI_FROM;ABI_TO\n40x;1;2\n"));

    assertFalse(analysis.isAccepted());
    assertEquals("MIG-E04", analysis.getErrors().get(0).getCode());
    assertTrue(analysis.getUpdates().isEmpty());
  }

  private String fingerprint() {
    return SnapshotFingerprint.fingerprint(table.rows());
  }

  @Test
  void applyMigrateChangesOnlyTheAbiAndKeepsTheOtherProperties() {
    ApplyResult result =
        service.applyMigrate(csv("moves.csv", "BIN;ABI_FROM;ABI_TO\n402360;07601;08000\n"), fingerprint(), "");

    assertTrue(result.isCompleted());
    Map<String, String> row = table.rows().get(0);
    assertEquals("08000", row.get("ABI"));
    assertEquals("07601", row.get("ISSUER_ID")); // untouched
    assertEquals("VISA", row.get("CIRCUIT"));
    assertEquals("4023600000000000000", row.get("LOW_RANGE"));
  }

  @Test
  void applyMigrateStoresTheBackupWithTheCsvName() {
    ApplyResult result =
        service.applyMigrate(csv("moves di dicembre.csv", "BIN;ABI_FROM;ABI_TO\n402360;07601;08000\n"), fingerprint(), "move");

    assertEquals("migrate", result.getBackup().getOperation());
    assertEquals("moves di dicembre.csv", result.getBackup().getSourceFile());
    assertEquals("move", result.getBackup().getLabel());
    assertTrue(events.get(0).startsWith("backup "));
  }

  @Test
  void applyMigrateWithNothingToUpdateTakesNoBackup() {
    ApplyResult result =
        service.applyMigrate(csv("moves.csv", "BIN;ABI_FROM;ABI_TO\n999999;1;2\n"), fingerprint(), "");

    assertFalse(result.isApplied());
    assertTrue(events.isEmpty());
  }

  @Test
  void applyMigrateWithAStaleFingerprintIs409() {
    String stale = fingerprint();
    table.apply(List.of(new TableOperation.Upsert(tableRow("999999", "1"))));
    events.clear();

    AppException error =
        assertThrows(
            AppException.class,
            () -> service.applyMigrate(csv("moves.csv", "BIN;ABI_FROM;ABI_TO\n402360;07601;08000\n"), stale, ""));

    assertEquals(HttpStatus.CONFLICT, error.getHttpStatus());
    assertTrue(events.isEmpty());
  }

  @Test
  void applyMigrateWithAnErrorInTheFileIs422AndWritesNothing() {
    AppException error =
        assertThrows(
            AppException.class,
            () -> service.applyMigrate(csv("moves.csv", "BIN;ABI_FROM;ABI_TO\n402360;07601;08000\n40x;1;2\n"), fingerprint(), ""));

    assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, error.getHttpStatus());
    assertTrue(error.getMessage().contains("MIG-E04"));
    assertTrue(events.isEmpty());
  }

  @Test
  void aRowMovedTwiceInTheFileIsWrittenOnceWithItsFinalAbi() {
    ApplyResult result =
        service.applyMigrate(
            csv("moves.csv", "BIN;ABI_FROM;ABI_TO\n402360;07601;08000\n402360;08000;09000\n"), fingerprint(), "");

    assertTrue(result.isCompleted());
    assertEquals(1, result.getWritten());
    assertEquals("09000", table.rows().get(0).get("ABI"));
  }

  @Test
  void aRowChangedByAnotherWriterAfterTheReadIsReportedAsAFailure() {
    // The table changes between the read of the apply and its write: the ETag no longer matches.
    InMemoryBinTableStore racing =
        new InMemoryBinTableStore(events) {
          private boolean interfered;

          @Override
          public List<OperationResult> apply(List<TableOperation> operations) {
            if (!interfered && !operations.isEmpty()) {
              interfered = true;
              super.apply(List.of(new TableOperation.Upsert(tableRow("402360", "55555"))));
            }
            return super.apply(operations);
          }
        }.with(List.of(tableRow("402360", "07601")));
    BinTableProperties properties = new BinTableProperties("uat", "AccountName=pagopauafm;AccountKey=NOT-A-REAL-KEY");
    BinTableBackupService backupService =
        new BinTableBackupService(
            properties, racing, backups, Clock.fixed(Instant.parse("2026-12-09T10:14:51Z"), ZoneOffset.UTC));
    BinTableWriteService racingService =
        new BinTableWriteService(
            new BinTableService(properties, racing), racing, new ApplyRunner(racing, backupService), backupService);

    ApplyResult result =
        racingService.applyMigrate(
            csv("moves.csv", "BIN;ABI_FROM;ABI_TO\n402360;07601;08000\n"),
            SnapshotFingerprint.fingerprint(racing.rows()),
            "");

    assertFalse(result.isCompleted());
    assertEquals(1, result.getFailed());
    assertEquals("55555", racing.rows().get(0).get("ABI")); // the other writer's change is kept
    assertTrue(result.getBackup().getBlobName().endsWith("_migrate.csv"));
  }
}
