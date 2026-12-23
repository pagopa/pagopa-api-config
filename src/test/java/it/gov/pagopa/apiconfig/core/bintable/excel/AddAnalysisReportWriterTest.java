package it.gov.pagopa.apiconfig.core.bintable.excel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import it.gov.pagopa.apiconfig.core.model.bintable.AddAnalysis;
import it.gov.pagopa.apiconfig.core.model.bintable.FindingDto;
import it.gov.pagopa.apiconfig.core.model.bintable.OverlapDto;
import java.io.ByteArrayInputStream;
import java.util.List;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

class AddAnalysisReportWriterTest {

  private static final String LOW = "5163030000000000000";
  private static final String HIGH = "5163039999999999999";

  private static FindingDto finding(String code, Integer row, String bin, String message) {
    return FindingDto.builder().code(code).row(row).bin(bin).message(message).build();
  }

  private static OverlapDto overlap(int row) {
    return OverlapDto.builder()
        .row(row)
        .bin("516303")
        .paddedBin("51630300")
        .abi("32875")
        .lowRange(LOW)
        .highRange(HIGH)
        .conflicts(
            List.of(
                OverlapDto.Conflict.builder()
                    .source("table")
                    .partitionKey("516303")
                    .rowKey("516303")
                    .abi("01030")
                    .lowRange(LOW)
                    .highRange(HIGH)
                    .build(),
                OverlapDto.Conflict.builder().source("file").fileRow(9).lowRange(LOW).highRange(HIGH).build()))
        .build();
  }

  private static Workbook read(byte[] xlsx) throws Exception {
    return new XSSFWorkbook(new ByteArrayInputStream(xlsx));
  }

  private static String text(Row row, int column) {
    Cell cell = row.getCell(column);
    return cell == null ? null : cell.getStringCellValue();
  }

  private static AddAnalysis analysis() {
    return AddAnalysis.builder()
        .errors(List.of(finding("ADD-E12", 16, "516303", "BIN 516303 is already inside an existing range"), finding("ADD-E02", null, null, "Missing column")))
        .warnings(List.of(finding("ADD-W01", 10, "512750", "PRODUCT_CATEGORY 'CREDIT' is not one of P/C/D/R")))
        .overlaps(List.of(overlap(16), overlap(44)))
        .build();
  }

  @Test
  void findingsSheetListsErrorsThenWarningsWithTypeCodeRowAndDescription() throws Exception {
    try (Workbook book = read(AddAnalysisReportWriter.write(analysis()))) {
      Sheet sheet = book.getSheet("Errori e avvisi");
      assertNotNull(sheet);
      Row header = sheet.getRow(0);
      assertEquals("Tipo", text(header, 0));
      assertEquals("Codice", text(header, 1));
      assertEquals("Riga", text(header, 2));
      assertEquals("BIN", text(header, 3));
      assertEquals("Descrizione", text(header, 4));

      assertEquals("Errore", text(sheet.getRow(1), 0));
      assertEquals("ADD-E12", text(sheet.getRow(1), 1));
      assertEquals("16", text(sheet.getRow(1), 2));
      assertEquals("516303", text(sheet.getRow(1), 3));
      assertEquals("BIN 516303 is already inside an existing range", text(sheet.getRow(1), 4));
      // a finding not tied to a row leaves the cell empty
      assertEquals("ADD-E02", text(sheet.getRow(2), 1));
      assertNull(text(sheet.getRow(2), 2));
      assertEquals("Avviso", text(sheet.getRow(3), 0));
      assertEquals("ADD-W01", text(sheet.getRow(3), 1));
      assertEquals(3, sheet.getLastRowNum());
    }
  }

  @Test
  void overlapsSheetHasOneLinePerConflictAndMarksTheBlockingOnes() throws Exception {
    try (Workbook book = read(AddAnalysisReportWriter.write(analysis()))) {
      Sheet sheet = book.getSheet("Sovrapposizioni");
      assertNotNull(sheet);
      assertEquals("Riga file", text(sheet.getRow(0), 0));
      assertEquals("Tipo", text(sheet.getRow(0), 1));
      // two overlaps with two conflicts each
      assertEquals(4, sheet.getLastRowNum());

      Row first = sheet.getRow(1);
      assertEquals("16", text(first, 0));
      assertEquals("Errore", text(first, 1)); // row 16 has ADD-E12
      assertEquals("516303", text(first, 2));
      assertEquals("32875", text(first, 3));
      assertEquals(LOW, text(first, 4));
      assertEquals(HIGH, text(first, 5));
      assertEquals("Tabella", text(first, 6));
      assertEquals("01030", text(first, 7));
      assertEquals("Avviso", text(sheet.getRow(3), 1)); // row 44 only overlaps
      assertEquals("File (riga 9)", text(sheet.getRow(2), 6));
    }
  }

  @Test
  void digitsAreWrittenAsTextNeverAsNumbers() throws Exception {
    try (Workbook book = read(AddAnalysisReportWriter.write(analysis()))) {
      // a 19-digit value would lose its digits as an Excel number
      Cell low = book.getSheet("Sovrapposizioni").getRow(1).getCell(4);
      assertEquals(CellType.STRING, low.getCellType());
      assertEquals(LOW, low.getStringCellValue());
    }
  }

  @Test
  void anAnalysisWithNothingToReportStillGivesAReadableFile() throws Exception {
    AddAnalysis clean = AddAnalysis.builder().errors(List.of()).warnings(List.of()).overlaps(List.of()).build();

    try (Workbook book = read(AddAnalysisReportWriter.write(clean))) {
      assertEquals(0, book.getSheet("Errori e avvisi").getLastRowNum());
      assertEquals(0, book.getSheet("Sovrapposizioni").getLastRowNum());
    }
  }
}
