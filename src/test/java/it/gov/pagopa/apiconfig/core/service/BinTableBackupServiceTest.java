package it.gov.pagopa.apiconfig.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.gov.pagopa.apiconfig.core.bintable.domain.BackupInfo;
import it.gov.pagopa.apiconfig.core.bintable.domain.BackupOperation;
import it.gov.pagopa.apiconfig.core.bintable.domain.Finding;
import it.gov.pagopa.apiconfig.core.bintable.domain.SnapshotFingerprint;
import it.gov.pagopa.apiconfig.core.bintable.fake.InMemoryBackupStore;
import it.gov.pagopa.apiconfig.core.bintable.fake.InMemoryBinTableStore;
import it.gov.pagopa.apiconfig.core.bintable.infra.BinTableProperties;
import it.gov.pagopa.apiconfig.core.exception.AppException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class BinTableBackupServiceTest {

  private static final String TABLE = "pagopauweuafmsaissuerrangetable";
  private static final Instant NOW = Instant.parse("2026-12-09T10:14:51Z");

  private InMemoryBinTableStore table;
  private InMemoryBackupStore backups;
  private BinTableBackupService service;

  private static Map<String, String> row(String bin, String abi) {
    return Map.of(
        "PartitionKey", bin, "RowKey", bin, "ABI", abi, "ISSUER_ID", abi, "CIRCUIT", "VISA",
        "LOW_RANGE", bin + "0".repeat(19 - bin.length()), "HIGH_RANGE", bin + "9".repeat(19 - bin.length()),
        "PRODUCT_CATEGORY", "D", "PRODUCT_TYPE", "", "PRODUCT_CODE", "");
  }

  @BeforeEach
  void setUp() {
    table = new InMemoryBinTableStore().with(List.of(row("402360", "07601"), row("510000", "03069")));
    backups = new InMemoryBackupStore();
    service = serviceAt(NOW);
  }

  private BinTableBackupService serviceAt(Instant now) {
    return new BinTableBackupService(
        new BinTableProperties("uat", "AccountName=pagopauafm;AccountKey=NOT-A-REAL-KEY"),
        table,
        backups,
        Clock.fixed(now, ZoneOffset.UTC));
  }

  // ---- create -------------------------------------------------------------------------------

  @Test
  void createUploadsTheCsvOfTheCurrentTableWithItsMetadata() {
    BackupInfo info = service.create(BackupOperation.MANUAL, "before the meeting", "");

    String name = TABLE + "/20261209T101451Z_manual.csv";
    assertEquals(name, info.blobName());
    assertEquals(SnapshotFingerprint.fingerprint(table.rows()), backups.metadata.get(name).get("sha256"));
    assertEquals("2", backups.metadata.get(name).get("row_count"));
    assertEquals("manual", backups.metadata.get(name).get("operation"));
    assertEquals("before%20the%20meeting", backups.metadata.get(name).get("label"));
    assertFalse(backups.metadata.get(name).containsKey("source_file"));
    assertEquals(2, info.rowCount());
  }

  @Test
  void createKeepsTheSourceFileSanitized() {
    service.create(BackupOperation.ADD, "", "C:\\x\\psp è.xlsx");

    Map<String, String> metadata = backups.metadata.get(TABLE + "/20261209T101451Z_add.csv");
    assertEquals("psp%20%C3%A8.xlsx", metadata.get("source_file"));
  }

  @Test
  void createFailsWhenTheUploadFailsAndSaysNothingWasWritten() {
    backups.failNextUpload();

    AppException error = assertThrows(AppException.class, () -> service.create(BackupOperation.ADD, "", ""));

    assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, error.getHttpStatus());
    assertTrue(backups.blobs.isEmpty());
  }

  @Test
  void createFailsOnANameCollisionInTheSameSecond() {
    service.create(BackupOperation.ADD, "", "");

    assertThrows(AppException.class, () -> service.create(BackupOperation.ADD, "", ""));
  }

  @Test
  void aLabelLongerThan200CharactersIsABadRequest() {
    AppException error =
        assertThrows(AppException.class, () -> service.create(BackupOperation.MANUAL, "x".repeat(201), ""));

    assertEquals(HttpStatus.BAD_REQUEST, error.getHttpStatus());
  }

  // ---- list ---------------------------------------------------------------------------------

  @Test
  void listFiltersByPeriodAndSortsByTime() {
    serviceAt(Instant.parse("2026-12-09T12:00:00Z")).create(BackupOperation.MIGRATE, "", "");
    serviceAt(Instant.parse("2026-12-08T09:00:00Z")).create(BackupOperation.ADD, "", "");
    serviceAt(Instant.parse("2026-12-10T09:00:00Z")).create(BackupOperation.MANUAL, "", "");

    List<BackupInfo> all = service.list(null, null);
    List<BackupInfo> inPeriod =
        service.list(Instant.parse("2026-12-09T00:00:00Z"), Instant.parse("2026-12-09T23:59:59Z"));

    assertEquals(List.of("add", "migrate", "manual"), all.stream().map(BackupInfo::operation).toList());
    assertEquals(List.of("migrate"), inPeriod.stream().map(BackupInfo::operation).toList());
  }

  @Test
  void listReturnsBackupsOfTheCliWithAnEmptySourceFile() {
    backups.upload(
        TABLE + "/20261201T080000Z_add.csv",
        SnapshotFingerprint.serializeRows(table.rows()),
        Map.of("operation", "add", "row_count", "2", "label", "Aggiunta"));

    BackupInfo info = service.list(null, null).get(0);

    assertEquals("", info.sourceFile());
    assertEquals("Aggiunta", info.label());
  }

  // ---- download -----------------------------------------------------------------------------

  @Test
  void downloadReturnsTheRowsOfAVerifiedBackup() {
    BinTableBackupService.Downloaded downloaded =
        service.download(service.create(BackupOperation.MANUAL, "", "").blobName());

    assertEquals(2, downloaded.rows().size());
    assertTrue(downloaded.findings().isEmpty());
  }

  @Test
  void downloadAcceptsJustTheNameWithoutTheTable() {
    service.create(BackupOperation.MANUAL, "", "");

    assertEquals(2, service.download("20261209T101451Z_manual.csv").rows().size());
  }

  @Test
  void downloadDetectsASha256Mismatch() {
    String name = service.create(BackupOperation.MANUAL, "", "").blobName();
    backups.blobs.put(name, "PartitionKey,RowKey\nx,x\n".getBytes()); // file changed after the backup

    AppException error = assertThrows(AppException.class, () -> service.download(name));

    assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, error.getHttpStatus());
    assertTrue(error.getMessage().contains("RST-E02"));
  }

  @Test
  void downloadDetectsARowCountMismatch() {
    byte[] csv = SnapshotFingerprint.serializeRows(table.rows());
    String name = TABLE + "/20261209T101451Z_manual.csv";
    backups.upload(
        name, csv, Map.of("sha256", SnapshotFingerprint.sha256(csv), "row_count", "5"));

    AppException error = assertThrows(AppException.class, () -> service.download(name));

    assertTrue(error.getMessage().contains("RST-E02"));
  }

  @Test
  void downloadWarnsWhenThereIsNoIntegrityMetadata() {
    String name = TABLE + "/20261209T101451Z_manual.csv";
    backups.upload(name, SnapshotFingerprint.serializeRows(table.rows()), Map.of());

    BinTableBackupService.Downloaded downloaded = service.download(name);

    assertEquals(2, downloaded.rows().size());
    assertEquals(List.of("RST-W02"), downloaded.findings().stream().map(Finding::code).toList());
  }

  @Test
  void downloadOfAMalformedBackupIsRstE03() {
    String name = TABLE + "/20261209T101451Z_manual.csv";
    backups.upload(name, "ABI\n1\n".getBytes(), Map.of());

    AppException error = assertThrows(AppException.class, () -> service.download(name));

    assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, error.getHttpStatus());
    assertTrue(error.getMessage().contains("RST-E03"));
  }

  @Test
  void downloadOfAMissingBackupIs404() {
    AppException error = assertThrows(AppException.class, () -> service.download("20250101T000000Z_add.csv"));

    assertEquals(HttpStatus.NOT_FOUND, error.getHttpStatus());
    assertTrue(error.getMessage().contains("RST-E01"));
  }

  // ---- delete -------------------------------------------------------------------------------

  @Test
  void deleteRemovesTheBlobGivenTheShortNameOrTheFullOne() {
    BackupInfo first = serviceAt(Instant.parse("2026-12-08T09:00:00Z")).create(BackupOperation.ADD, "", "");
    BackupInfo second = serviceAt(Instant.parse("2026-12-09T09:00:00Z")).create(BackupOperation.MANUAL, "", "");

    service.delete(first.blobName().substring(first.blobName().indexOf('/') + 1));
    service.delete(second.blobName());

    assertEquals(0, service.list(null, null).size());
    assertTrue(backups.blobs.isEmpty());
  }

  @Test
  void deletingAnUnknownBackupIs404AndTouchesNothing() {
    BackupInfo kept = serviceAt(Instant.parse("2026-12-08T09:00:00Z")).create(BackupOperation.ADD, "", "");

    AppException error = assertThrows(AppException.class, () -> service.delete("20990101T000000Z_manual.csv"));

    assertEquals(HttpStatus.NOT_FOUND, error.getHttpStatus());
    assertTrue(backups.blobs.containsKey(kept.blobName()));
  }

  @Test
  void aNameWithLineBreaksIsNeverFoundAndTouchesNothing() {
    BackupInfo kept = serviceAt(Instant.parse("2026-12-08T09:00:00Z")).create(BackupOperation.ADD, "", "");
    String forged = kept.blobName() + "\r\nINFO forged log line";

    AppException error = assertThrows(AppException.class, () -> service.delete(forged));

    assertEquals(HttpStatus.NOT_FOUND, error.getHttpStatus());
    assertTrue(backups.blobs.containsKey(kept.blobName()));
  }

  @Test
  void aBlobOfAnotherTableCannotBeDeleted() {
    backups.upload("othertable/20261201T080000Z_add.csv", "PartitionKey,RowKey\n".getBytes(), Map.of("operation", "add"));

    AppException error = assertThrows(AppException.class, () -> service.delete("othertable/20261201T080000Z_add.csv"));

    assertEquals(HttpStatus.NOT_FOUND, error.getHttpStatus());
    assertTrue(backups.blobs.containsKey("othertable/20261201T080000Z_add.csv"));
  }
}
