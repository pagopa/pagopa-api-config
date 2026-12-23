package it.gov.pagopa.apiconfig.core.bintable.excel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.gov.pagopa.apiconfig.core.bintable.domain.CheckFailedException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

/** Workbooks are built in memory with POI so the tests control the cell TYPE of every cell. */
class ExcelReaderTest {

  private static final String[] HEADER = {
    "BIN", "ABI", "CIRCUIT", "LOW_RANGE", "HIGH_RANGE", "PRODUCT_CATEGORY"
  };

  private static byte[] workbook(String[] header, Consumer<Sheet> fill) throws IOException {
    try (XSSFWorkbook wb = new XSSFWorkbook();
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      Sheet sheet = wb.createSheet("bins");
      Row head = sheet.createRow(0);
      for (int i = 0; i < header.length; i++) {
        head.createCell(i).setCellValue(header[i]);
      }
      fill.accept(sheet);
      wb.getCreationHelper().createFormulaEvaluator().evaluateAll(); // store formula results
      wb.write(out);
      return out.toByteArray();
    }
  }

  private static void textRow(Sheet sheet, int rowIndex, String... values) {
    Row row = sheet.createRow(rowIndex);
    for (int i = 0; i < values.length; i++) {
      row.createCell(i).setCellValue(values[i]);
    }
  }

  private static List<Map<String, String>> read(byte[] xlsx) {
    return ExcelReader.read(new ByteArrayInputStream(xlsx));
  }

  private static CheckFailedException failure(byte[] xlsx) {
    return assertThrows(CheckFailedException.class, () -> read(xlsx));
  }

  @Test
  void textCellsAreReadTrimmedAndKeyedByHeader() throws IOException {
    byte[] xlsx =
        workbook(HEADER, s -> textRow(s, 1, " 402360 ", "07601", "VISA", "4023600000000000000", "4023609999999999999", "D - Debito"));

    List<Map<String, String>> rows = read(xlsx);

    assertEquals(1, rows.size());
    assertEquals("402360", rows.get(0).get("BIN"));
    assertEquals("07601", rows.get(0).get("ABI")); // leading zero survives because the cell is text
    assertEquals("D - Debito", rows.get(0).get("PRODUCT_CATEGORY"));
  }

  @Test
  void numericCellInATextOnlyColumnRejectsTheFileWithTheAffectedRows() throws IOException {
    byte[] xlsx =
        workbook(
            HEADER,
            s -> {
              textRow(s, 1, "402360", "x", "VISA", "4023600000000000000", "4023609999999999999", "D");
              s.getRow(1).getCell(1).setCellValue(7601); // numeric ABI: Excel would drop the leading zero
            });

    CheckFailedException error = failure(xlsx);

    assertEquals("ADD-E03", error.getCode());
    assertTrue(error.getMessage().contains("row 2: ABI"), error.getMessage());
  }

  @Test
  void booleanAndDateCellsInATextOnlyColumnAreRefusedToo() throws IOException {
    byte[] xlsx =
        workbook(
            HEADER,
            s -> {
              textRow(s, 1, "x", "x", "VISA", "4023600000000000000", "4023609999999999999", "D");
              s.getRow(1).getCell(0).setCellValue(true);
              s.getRow(1).getCell(3).setCellValue(new Date());
            });

    CheckFailedException error = failure(xlsx);

    assertEquals("ADD-E03", error.getCode());
    assertTrue(error.getMessage().contains("row 2: BIN, LOW_RANGE"), error.getMessage());
  }

  @Test
  void formulaCellsAreJudgedByTheirResultType() throws IOException {
    byte[] textFormula =
        workbook(
            HEADER,
            s -> {
              textRow(s, 1, "x", "07601", "VISA", "4023600000000000000", "4023609999999999999", "D");
              s.getRow(1).getCell(0).setCellFormula("\"40\"&\"2360\"");
            });
    byte[] numericFormula =
        workbook(
            HEADER,
            s -> {
              textRow(s, 1, "x", "07601", "VISA", "4023600000000000000", "4023609999999999999", "D");
              s.getRow(1).getCell(0).setCellFormula("402360+0");
            });

    assertEquals("402360", read(textFormula).get(0).get("BIN"));
    assertEquals("ADD-E03", failure(numericFormula).getCode());
  }

  @Test
  void numbersInOtherColumnsBecomePlainText() throws IOException {
    byte[] xlsx =
        workbook(
            new String[] {"BIN", "ABI", "CIRCUIT", "LOW_RANGE", "HIGH_RANGE", "PRODUCT_CATEGORY", "PRODUCT_TYPE", "PRODUCT_CODE"},
            s -> {
              textRow(s, 1, "402360", "07601", "VISA", "4023600000000000000", "4023609999999999999", "D");
              s.getRow(1).createCell(6).setCellValue(2); // whole number: "2", not "2.0"
              s.getRow(1).createCell(7).setCellValue(2.5);
            });

    Map<String, String> row = read(xlsx).get(0);

    assertEquals("2", row.get("PRODUCT_TYPE"));
    assertEquals("2.5", row.get("PRODUCT_CODE"));
  }

  @Test
  void missingRequiredColumnsAreReportedTogether() throws IOException {
    byte[] xlsx = workbook(new String[] {"BIN", "CIRCUIT", "LOW_RANGE", "HIGH_RANGE"}, s -> {});

    CheckFailedException error = failure(xlsx);

    assertEquals("ADD-E02", error.getCode());
    assertTrue(error.getMessage().contains("ABI, PRODUCT_CATEGORY"), error.getMessage());
  }

  @Test
  void blankCellsAreEmptyStringsAndBlankLinesKeepTheRowNumbering() throws IOException {
    byte[] xlsx =
        workbook(
            HEADER,
            s -> {
              textRow(s, 1, "402360", "07601", "VISA", "4023600000000000000", "4023609999999999999", "D");
              // sheet row 2 (Excel line 3) is missing altogether
              textRow(s, 3, "402361", "", "VISA", "4023610000000000000", "4023619999999999999", "D");
            });

    List<Map<String, String>> rows = read(xlsx);

    assertEquals(3, rows.size()); // index + 2 must still be the Excel line number
    assertEquals("", rows.get(1).get("BIN"));
    assertEquals(HEADER.length, rows.get(1).size()); // every row carries every header column
    assertEquals("402361", rows.get(2).get("BIN"));
    assertEquals("", rows.get(2).get("ABI"));
  }

  @Test
  void onlyTheFirstTenAffectedRowsAreListedInTheNumericCellsMessage() throws IOException {
    byte[] xlsx =
        workbook(
            HEADER,
            s -> {
              for (int i = 1; i <= 12; i++) {
                textRow(s, i, "x", "07601", "VISA", "4023600000000000000", "4023609999999999999", "D");
                s.getRow(i).getCell(0).setCellValue(402360 + i);
              }
            });

    String message = failure(xlsx).getMessage();

    assertTrue(message.contains("row 11: BIN"), message); // tenth affected row (Excel line 11)
    assertFalse(message.contains("row 12:"), message);
    assertTrue(message.endsWith(" ..."), message);
  }

  @Test
  void headerOnlySheetGivesNoRows() throws IOException {
    assertEquals(List.of(), read(workbook(HEADER, s -> {})));
  }

  @Test
  void unreadableInputIsReportedAsAddE01NotAsAnException() {
    byte[] garbage = "this is not an excel file".getBytes();

    assertEquals("ADD-E01", failure(garbage).getCode());
    assertEquals("ADD-E01", failure(new byte[0]).getCode());
  }
}
