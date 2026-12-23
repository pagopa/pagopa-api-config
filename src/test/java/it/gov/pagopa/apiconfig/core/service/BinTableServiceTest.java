package it.gov.pagopa.apiconfig.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import it.gov.pagopa.apiconfig.core.bintable.domain.SnapshotFingerprint;
import it.gov.pagopa.apiconfig.core.bintable.infra.BinTableProperties;
import it.gov.pagopa.apiconfig.core.bintable.port.BinTableReader;
import it.gov.pagopa.apiconfig.core.exception.AppException;
import it.gov.pagopa.apiconfig.core.model.bintable.AddAnalysis;
import it.gov.pagopa.apiconfig.core.model.bintable.BinTableInfo;
import it.gov.pagopa.apiconfig.core.model.bintable.BinTableRows;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;

class BinTableServiceTest {

  private static final String CONNECTION_STRING =
      "DefaultEndpointsProtocol=https;AccountName=pagopauafm;AccountKey=NOT-A-REAL-KEY";

  private BinTableReader reader;
  private BinTableService service;

  @BeforeEach
  void setUp() {
    reader = mock(BinTableReader.class);
    service = new BinTableService(new BinTableProperties("uat", CONNECTION_STRING), reader);
  }

  private static Map<String, String> tableRow(String pk, String abi, String circuit) {
    return Map.of(
        "PartitionKey", pk, "RowKey", pk, "ABI", abi, "ISSUER_ID", abi, "CIRCUIT", circuit,
        "LOW_RANGE", pk + "0".repeat(19 - pk.length()), "HIGH_RANGE", pk + "9".repeat(19 - pk.length()),
        "PRODUCT_CATEGORY", "D", "PRODUCT_TYPE", "", "PRODUCT_CODE", "");
  }

  /** Excel with the six required columns; each row is six text cells. */
  private static MockMultipartFile excel(String[]... rows) throws IOException {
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
      return new MockMultipartFile("file", "psp.xlsx", "application/octet-stream", out.toByteArray());
    }
  }

  private static String[] pspRow(String bin, String abi) {
    return new String[] {
      bin, abi, "VISA", bin + "0".repeat(19 - bin.length()), bin + "9".repeat(19 - bin.length()), "D - Debito"
    };
  }

  // ---- configuration ---------------------------------------------------------------------

  @Test
  void everyOperationFailsClearlyWhenTheFeatureIsNotConfigured() throws IOException {
    BinTableService notConfigured =
        new BinTableService(new BinTableProperties("", ""), reader);

    AppException info = assertThrows(AppException.class, notConfigured::info);
    assertThrows(AppException.class, () -> notConfigured.rows(null, null, null, 0, 10));
    assertThrows(AppException.class, () -> notConfigured.analyzeAdd(excel(), false));

    assertEquals(HttpStatus.SERVICE_UNAVAILABLE, info.getHttpStatus());
    assertEquals("BIN table not configured", info.getTitle());
    verifyNoInteractions(reader);
  }

  @Test
  void infoShowsEnvironmentTableAndAccountButNeverTheKey() {
    BinTableInfo info = service.info();

    assertEquals("UAT", info.getEnvironment());
    assertEquals("pagopauweuafmsaissuerrangetable", info.getTableName());
    assertEquals("pagopauafm", info.getStorageAccount());
    assertFalse(info.toString().contains("NOT-A-REAL-KEY"));
  }

  // ---- rows ------------------------------------------------------------------------------

  @Test
  void rowsAreFilteredByBinPrefixAbiAndCircuitIgnoringCase() {
    when(reader.readSnapshot())
        .thenReturn(
            List.of(
                tableRow("402360", "36081", "VISA"),
                tableRow("402361", "07601", "MASTERCARD"),
                tableRow("555555", "36081", "visa")));

    assertEquals(2, service.rows("4023", null, null, 0, 10).getRows().size());
    assertEquals(2, service.rows(null, "36081", null, 0, 10).getRows().size());
    assertEquals(2, service.rows(null, null, "Visa", 0, 10).getRows().size());
    assertEquals(1, service.rows("4023", "36081", "VISA", 0, 10).getRows().size());
    assertEquals(3, service.rows("  ", "", "", 0, 10).getRows().size()); // blank filter = no filter
  }

  @Test
  void abiFilterMatchesPrefixAndCircuitFilterMatchesAnyPartIgnoringCase() {
    when(reader.readSnapshot())
        .thenReturn(
            List.of(
                tableRow("403027", "01030", "VISA"),
                tableRow("10306", "01030", "Bancomat\\PagoBancomat"),
                tableRow("510000", "03069", "MASTERCARD")));

    // typing "0103" must already show the ABI 01030 rows, not an empty table
    assertEquals(2, service.rows(null, "0103", null, 0, 10).getRows().size());
    assertEquals(3, service.rows(null, "0", null, 0, 10).getRows().size());
    assertEquals(0, service.rows(null, "103", null, 0, 10).getRows().size()); // a prefix, not "contains"
    assertEquals(1, service.rows(null, null, "pagoban", 0, 10).getRows().size());
    assertEquals(1, service.rows(null, null, "CARD", 0, 10).getRows().size()); // MASTERCARD
  }

  @Test
  void rowsToleratesLegacyRowsWithMissingProperties() {
    Map<String, String> legacy = Map.of("PartitionKey", "111111", "RowKey", "");
    when(reader.readSnapshot()).thenReturn(List.of(legacy, tableRow("402360", "36081", "VISA")));

    // A row that lacks a property never matches a filter on it, and never makes the call fail.
    assertEquals(1, service.rows(null, "36081", null, 0, 10).getRows().size());
    assertEquals(1, service.rows(null, null, "VISA", 0, 10).getRows().size());
    assertEquals(1, service.rows("1111", null, null, 0, 10).getRows().size());
    assertEquals(2, service.rows(null, null, null, 0, 10).getRows().size());
  }

  @Test
  void rowsArePaginatedWithTheSharedPageInfo() {
    when(reader.readSnapshot())
        .thenReturn(
            List.of(
                tableRow("400000", "1", "V"), tableRow("400001", "1", "V"), tableRow("400002", "1", "V"),
                tableRow("400003", "1", "V"), tableRow("400004", "1", "V")));

    BinTableRows last = service.rows(null, null, null, 2, 2);

    assertEquals(1, last.getRows().size());
    assertEquals("400004", last.getRows().get(0).get("PartitionKey"));
    assertEquals(3, last.getPageInfo().getTotalPages());
    assertEquals(5L, last.getPageInfo().getTotalItems());
    assertEquals(1, last.getPageInfo().getItemsFound());
    assertTrue(service.rows(null, null, null, 9, 2).getRows().isEmpty()); // beyond the end: empty, not an error
  }

  @Test
  void aHugeLimitDoesNotOverflowThePagination() {
    when(reader.readSnapshot())
        .thenReturn(List.of(tableRow("400000", "1", "V"), tableRow("400001", "1", "V"), tableRow("400002", "1", "V")));

    BinTableRows first = service.rows(null, null, null, 0, Integer.MAX_VALUE);
    BinTableRows second = service.rows(null, null, null, 1, Integer.MAX_VALUE);

    assertEquals(3, first.getRows().size());
    assertEquals(1, first.getPageInfo().getTotalPages());
    assertTrue(second.getRows().isEmpty()); // beyond the end, not a 500
    assertEquals(1, second.getPageInfo().getTotalPages());
  }

  // ---- analyze add -----------------------------------------------------------------------

  @Test
  void aValidFileIsAcceptedAndCarriesTheFingerprintOfTheTable() throws IOException {
    List<Map<String, String>> table = List.of(tableRow("555555", "36081", "VISA"));
    when(reader.readSnapshot()).thenReturn(table);

    AddAnalysis analysis = service.analyzeAdd(excel(pspRow("402360", "07601")), false);

    assertTrue(analysis.isAccepted());
    assertEquals(1, analysis.getToInsert().size());
    assertEquals(List.of(2), analysis.getInsertRows());
    assertEquals(SnapshotFingerprint.fingerprint(table), analysis.getFingerprint());
    assertEquals("UAT", analysis.getInfo().getEnvironment());
    assertTrue(analysis.getErrors().isEmpty());
  }

  @Test
  void everyFindingTiedToARowCarriesTheBinOfThatRow() throws IOException {
    when(reader.readSnapshot()).thenReturn(List.of());
    // row 2: ranges longer than the BIN allows (error); row 3: a category that is not P/C/D/R (warning)
    String[] precise = {"511650", "01030", "VISA", "5116500100000000000", "5116500999999999999", "D - Debito"};
    String[] unusual = {"512750", "01030", "VISA", "5127500000000000000", "5127509999999999999", "CREDIT"};

    AddAnalysis analysis = service.analyzeAdd(excel(precise, unusual), false);

    assertEquals("511650", analysis.getErrors().get(0).getBin());
    assertEquals("512750", analysis.getWarnings().get(0).getBin());
  }

  @Test
  void aFindingNotTiedToARowHasNoBin() throws IOException {
    // an empty file: the missing columns are reported for the file, not for a row
    AddAnalysis analysis = service.analyzeAdd(new MockMultipartFile("file", "psp.xlsx", null, new byte[] {1}), false);

    assertEquals(null, analysis.getErrors().get(0).getBin());
  }

  @Test
  void aNumericCellRejectsTheFileWithAddE03() throws IOException {
    // A numeric ABI cell: built by hand because excel() only writes text cells.
    byte[] xlsx;
    try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      Sheet sheet = wb.createSheet();
      String[] header = {"BIN", "ABI", "CIRCUIT", "LOW_RANGE", "HIGH_RANGE", "PRODUCT_CATEGORY"};
      Row head = sheet.createRow(0);
      for (int c = 0; c < header.length; c++) {
        head.createCell(c).setCellValue(header[c]);
      }
      Row row = sheet.createRow(1);
      row.createCell(0).setCellValue("402360");
      row.createCell(1).setCellValue(7601);
      wb.write(out);
      xlsx = out.toByteArray();
    }

    AddAnalysis analysis = service.analyzeAdd(new MockMultipartFile("file", "psp.xlsx", null, xlsx), false);

    assertFalse(analysis.isAccepted());
    assertEquals("ADD-E03", analysis.getErrors().get(0).getCode());
    assertTrue(analysis.getToInsert().isEmpty());
    assertEquals(null, analysis.getFingerprint()); // the table was not even read
    verifyNoInteractions(reader);
  }

  @Test
  void theSameBinTwiceInTheFileGivesAddE12AndAFileOverlap() throws IOException {
    when(reader.readSnapshot()).thenReturn(List.of());

    AddAnalysis analysis =
        service.analyzeAdd(excel(pspRow("402360", "07601"), pspRow("402360", "07601")), false);

    assertFalse(analysis.isAccepted());
    assertEquals("ADD-E12", analysis.getErrors().get(0).getCode());
    assertEquals(3, analysis.getErrors().get(0).getRow());
    assertEquals("file", analysis.getOverlaps().get(0).getConflicts().get(0).getSource());
    assertEquals(1, analysis.getSummaryByCode().get("ADD-E12"));
  }

  @Test
  void aCorruptFileIsAReportedErrorNotAnException() {
    AddAnalysis analysis =
        service.analyzeAdd(new MockMultipartFile("file", "psp.xlsx", null, "not excel".getBytes()), false);

    assertFalse(analysis.isAccepted());
    assertEquals("ADD-E01", analysis.getErrors().get(0).getCode());
    verifyNoInteractions(reader);
  }

  @Test
  void aHeaderOnlyFileIsAcceptedWithNothingToDo() throws IOException {
    when(reader.readSnapshot()).thenReturn(List.of());

    AddAnalysis analysis = service.analyzeAdd(excel(), false);

    assertTrue(analysis.isAccepted());
    assertTrue(analysis.getToInsert().isEmpty());
  }

  @Test
  void updateModeListsTheReplacedAbisAndTheRowsToDelete() throws IOException {
    when(reader.readSnapshot())
        .thenReturn(List.of(tableRow("402361", "07601", "VISA"), tableRow("555555", "36081", "VISA")));

    AddAnalysis analysis = service.analyzeAdd(excel(pspRow("402360", "07601")), true);

    assertTrue(analysis.isAccepted());
    assertTrue(analysis.isUpdate());
    assertEquals(List.of("07601"), analysis.getAbisReplaced());
    assertEquals(1, analysis.getToDelete().size());
  }
}
