package it.gov.pagopa.apiconfig.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.gov.pagopa.apiconfig.core.bintable.domain.SnapshotFingerprint;
import it.gov.pagopa.apiconfig.core.bintable.fake.InMemoryBackupStore;
import it.gov.pagopa.apiconfig.core.bintable.fake.InMemoryBinTableStore;
import it.gov.pagopa.apiconfig.core.bintable.infra.BinTableProperties;
import it.gov.pagopa.apiconfig.core.exception.AppException;
import it.gov.pagopa.apiconfig.core.model.bintable.ApplyResult;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;

class BinTableWriteServiceAddTest {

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

  /** One Excel row [BIN, ABI, CIRCUIT, LOW, HIGH, CATEGORY] with the ranges of a plain BIN. */
  private static String[] fileRow(String bin, String abi) {
    return new String[] {
      bin, abi, "VISA", bin + "0".repeat(19 - bin.length()), bin + "9".repeat(19 - bin.length()), "D - Debito"
    };
  }

  private static MockMultipartFile excel(String filename, String[]... rows) throws IOException {
    try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      Sheet sheet = wb.createSheet();
      String[] header = {"BIN", "ABI", "CIRCUIT", "LOW_RANGE", "HIGH_RANGE", "PRODUCT_CATEGORY"};
      for (int r = 0; r <= rows.length; r++) {
        Row row = sheet.createRow(r);
        String[] values = r == 0 ? header : rows[r - 1];
        for (int c = 0; c < values.length; c++) {
          row.createCell(c).setCellValue(values[c]);
        }
      }
      wb.write(out);
      return new MockMultipartFile("file", filename, "application/octet-stream", out.toByteArray());
    }
  }

  @BeforeEach
  void setUp() {
    events = new ArrayList<>();
    table = new InMemoryBinTableStore(events).with(List.of(tableRow("402360", "07601")));
    backups = new InMemoryBackupStore(events);
    events.clear();
    BinTableProperties properties =
        new BinTableProperties("uat", "AccountName=pagopauafm;AccountKey=NOT-A-REAL-KEY");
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

  @Test
  void applyAddInsertsRowsAndStoresTheBackupWithTheExcelName() throws Exception {
    ApplyResult result =
        service.applyAdd(excel("nexi bins.xlsx", fileRow("510000", "03069")), false, fingerprint(), "new PSP");

    assertTrue(result.isCompleted());
    assertEquals(1, result.getWritten());
    assertEquals(2, table.rows().size());
    assertEquals("03069", table.rows().get(1).get("ABI"));
    assertEquals("D", table.rows().get(1).get("PRODUCT_CATEGORY"));
    assertEquals("add", result.getBackup().getOperation());
    assertEquals("nexi bins.xlsx", result.getBackup().getSourceFile());
    assertEquals("new PSP", result.getBackup().getLabel());
    // the backup is the table BEFORE the add
    assertEquals(1, result.getBackup().getRowCount());
  }

  @Test
  void applyAddUpdateDeletesTheReplacedAbiThenInserts() throws Exception {
    ApplyResult result =
        service.applyAdd(excel("psp.xlsx", fileRow("402370", "07601")), true, fingerprint(), "");

    assertTrue(result.isCompleted());
    assertEquals("add-update", result.getBackup().getOperation());
    assertEquals(List.of("402370"), table.rows().stream().map(r -> r.get("PartitionKey")).toList());
    int deleted = events.indexOf("write Delete 402360/402360");
    int inserted = events.indexOf("write Insert 402370/402370");
    assertTrue(events.get(0).startsWith("backup "));
    assertTrue(deleted > 0 && inserted > deleted);
  }

  @Test
  void applyAddUpdateStopsBeforeTheInsertWhenTheDeleteFails() throws Exception {
    table.failOn("402360");

    ApplyResult result =
        service.applyAdd(excel("psp.xlsx", fileRow("402370", "07601")), true, fingerprint(), "");

    assertFalse(result.isCompleted());
    assertEquals(1, result.getNotAttempted());
    assertEquals(List.of("402360"), table.rows().stream().map(r -> r.get("PartitionKey")).toList());
    assertTrue(events.stream().noneMatch(e -> e.startsWith("write Insert")));
  }

  @Test
  void applyAddRejectsAFileWithBlockingErrorsAndWritesNothing() throws Exception {
    String[] shortRange = {"510000", "03069", "VISA", "510000", "5100009999999999999", "D"};

    AppException error =
        assertThrows(
            AppException.class,
            () -> service.applyAdd(excel("psp.xlsx", shortRange), false, fingerprint(), ""));

    assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, error.getHttpStatus());
    assertTrue(error.getMessage().contains("ADD-E08"));
    assertTrue(events.isEmpty());
  }

  @Test
  void applyAddWithAStaleFingerprintIs409() throws Exception {
    String stale = fingerprint();
    table.apply(List.of(new it.gov.pagopa.apiconfig.core.bintable.port.TableOperation.Upsert(tableRow("999999", "1"))));
    events.clear();

    AppException error =
        assertThrows(
            AppException.class,
            () -> service.applyAdd(excel("psp.xlsx", fileRow("510000", "03069")), false, stale, ""));

    assertEquals(HttpStatus.CONFLICT, error.getHttpStatus());
    assertTrue(events.isEmpty());
  }

  @Test
  void applyAddWithAnUnreadableFileIs422() {
    MockMultipartFile notAnExcel = new MockMultipartFile("file", "x.xlsx", "application/octet-stream", new byte[] {1, 2});

    AppException error =
        assertThrows(AppException.class, () -> service.applyAdd(notAnExcel, false, fingerprint(), ""));

    assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, error.getHttpStatus());
    assertTrue(error.getMessage().contains("ADD-E0"));
    assertTrue(events.isEmpty());
  }

  @Test
  void applyAddOfAFileThatChangesNothingTakesNoBackup() throws Exception {
    // update with a file whose rows equal... an empty file: nothing to insert, nothing to delete
    ApplyResult result = service.applyAdd(excel("empty.xlsx"), false, fingerprint(), "");

    assertFalse(result.isApplied());
    assertTrue(events.isEmpty());
  }
}
