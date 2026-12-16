package it.gov.pagopa.apiconfig.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.gov.pagopa.apiconfig.core.bintable.domain.ChangeSet;
import it.gov.pagopa.apiconfig.core.bintable.domain.ChangeSet.Operation;
import it.gov.pagopa.apiconfig.core.bintable.domain.SnapshotFingerprint;
import it.gov.pagopa.apiconfig.core.bintable.fake.InMemoryBackupStore;
import it.gov.pagopa.apiconfig.core.bintable.fake.InMemoryBinTableStore;
import it.gov.pagopa.apiconfig.core.bintable.infra.BinTableProperties;
import it.gov.pagopa.apiconfig.core.bintable.port.TableOperation;
import it.gov.pagopa.apiconfig.core.exception.AppException;
import it.gov.pagopa.apiconfig.core.model.bintable.ApplyResult;
import it.gov.pagopa.apiconfig.core.model.bintable.ChangeSetAnalysis;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class BinTableWriteServiceChangesTest {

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

  @BeforeEach
  void setUp() {
    events = new ArrayList<>();
    table = new InMemoryBinTableStore(events).with(List.of(tableRow("402360", "07601"), tableRow("510000", "03069")));
    backups = new InMemoryBackupStore(events);
    BinTableProperties properties = new BinTableProperties("uat", "AccountName=pagopauafm;AccountKey=NOT-A-REAL-KEY");
    BinTableBackupService backupService =
        new BinTableBackupService(
            properties, table, backups, Clock.fixed(Instant.parse("2026-12-09T10:14:51Z"), ZoneOffset.UTC));
    service =
        new BinTableWriteService(
            new BinTableService(properties, table), table, new ApplyRunner(table, backupService), backupService);
  }

  private String fingerprint() {
    return SnapshotFingerprint.fingerprint(table.rows());
  }

  private static ChangeSet set(Operation... operations) {
    return new ChangeSet(List.of(operations));
  }

  private static Operation update(String bin, Map<String, String> values) {
    return new Operation("update", bin, bin, values);
  }

  private static Operation newRow(String bin, String abi) {
    return new Operation(
        "insert", null, null,
        Map.of("BIN", bin, "ABI", abi, "CIRCUIT", "VISA",
            "LOW_RANGE", bin + "0".repeat(19 - bin.length()), "HIGH_RANGE", bin + "9".repeat(19 - bin.length()),
            "PRODUCT_CATEGORY", "C - Credito"));
  }

  private Map<String, String> rowOf(String bin) {
    return table.rows().stream().filter(r -> r.get("PartitionKey").equals(bin)).findFirst().orElseThrow();
  }

  // ---- analyze ------------------------------------------------------------------------------

  @Test
  void analyzeReturnsTheChangesTheWarningsAndTheFingerprint() {
    ChangeSetAnalysis analysis =
        service.analyzeChanges(set(update("402360", Map.of("CIRCUIT", "MASTERCARD")), new Operation("delete", "510000", "510000", Map.of())));

    assertTrue(analysis.isAccepted());
    assertEquals(2, analysis.getChanges().size());
    assertEquals("MASTERCARD", analysis.getChanges().get(0).getAfter().get("CIRCUIT"));
    assertEquals("VISA", analysis.getChanges().get(0).getBefore().get("CIRCUIT"));
    assertEquals(Map.of("ROW-W03", 1), analysis.getSummaryByCode());
    assertEquals(fingerprint(), analysis.getFingerprint());
    assertTrue(events.isEmpty());
  }

  @Test
  void analyzeOfABadSetIsRejectedNotAnHttpError() {
    ChangeSetAnalysis analysis = service.analyzeChanges(set(update("999999", Map.of("CIRCUIT", "X"))));

    assertFalse(analysis.isAccepted());
    assertEquals("ROW-E02", analysis.getErrors().get(0).getCode());
    assertEquals(1, analysis.getErrors().get(0).getRow());
    assertTrue(analysis.getChanges().isEmpty());
  }

  // ---- apply --------------------------------------------------------------------------------

  @Test
  void applyWritesInsertUpdateAndDeleteAndStoresARowEditBackup() {
    String before = fingerprint();

    ApplyResult result =
        service.applyChanges(
            set(newRow("535500", "11111"), update("402360", Map.of("CIRCUIT", "MASTERCARD")), new Operation("delete", "510000", "510000", Map.of())),
            before, "fix");

    assertTrue(result.isCompleted());
    assertEquals(3, result.getWritten());
    assertEquals("row-edit", result.getBackup().getOperation());
    assertEquals("", result.getBackup().getSourceFile());
    assertEquals(before, backups.metadata.get(result.getBackup().getBlobName()).get("sha256"));
    assertEquals("MASTERCARD", rowOf("402360").get("CIRCUIT"));
    assertEquals("C", rowOf("535500").get("PRODUCT_CATEGORY"));
    assertTrue(table.rows().stream().noneMatch(r -> r.get("PartitionKey").equals("510000")));
    assertTrue(events.get(0).startsWith("backup "));
  }

  @Test
  void anUpdateOfALegacyRowChangingOnlyTheCircuitWorksAndKeepsItsRanges() {
    Map<String, String> legacy = new java.util.LinkedHashMap<>(tableRow("402360", "07601"));
    legacy.put("LOW_RANGE", "4023600000000000"); // 16 characters, as in production
    legacy.remove("PRODUCT_CODE"); // stored without the property
    table.with(List.of(legacy));

    ApplyResult result =
        service.applyChanges(set(update("402360", Map.of("CIRCUIT", "MASTERCARD"))), fingerprint(), "");

    assertTrue(result.isCompleted());
    assertEquals("4023600000000000", rowOf("402360").get("LOW_RANGE"));
    assertEquals("", rowOf("402360").get("PRODUCT_CODE")); // the missing property is now written
    assertTrue(result.getWarnings().isEmpty());
  }

  @Test
  void aBlockingErrorIs422AndNothingIsWritten() {
    AppException error =
        assertThrows(
            AppException.class,
            () -> service.applyChanges(set(newRow("535500", "11111"), update("999999", Map.of("CIRCUIT", "X"))), fingerprint(), ""));

    assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, error.getHttpStatus());
    assertTrue(error.getMessage().contains("ROW-E02"));
    assertTrue(events.isEmpty());
  }

  @Test
  void applyWithAStaleFingerprintIs409() {
    String stale = fingerprint();
    table.apply(List.of(new TableOperation.Upsert(tableRow("888888", "2"))));
    events.clear();

    AppException error =
        assertThrows(AppException.class, () -> service.applyChanges(set(update("402360", Map.of("CIRCUIT", "X"))), stale, ""));

    assertEquals(HttpStatus.CONFLICT, error.getHttpStatus());
    assertTrue(events.isEmpty());
  }

  @Test
  void anUpdateOfARowChangedByAnotherWriterAfterTheReadIsReportedAsAFailure() {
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
        racingService.applyChanges(
            set(update("402360", Map.of("CIRCUIT", "MASTERCARD"))), SnapshotFingerprint.fingerprint(racing.rows()), "");

    assertFalse(result.isCompleted());
    assertEquals(1, result.getFailed());
    assertEquals("VISA", racing.rows().get(0).get("CIRCUIT")); // the other writer's version is kept
  }
}
