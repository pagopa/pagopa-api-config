package it.gov.pagopa.apiconfig.core.bintable.excel;

import it.gov.pagopa.apiconfig.core.model.bintable.AddAnalysis;
import it.gov.pagopa.apiconfig.core.model.bintable.FindingDto;
import it.gov.pagopa.apiconfig.core.model.bintable.OverlapDto;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * Writes the analysis of a PSP file as an Excel report: the evidence of what the PSP has to fix.
 *
 * <p>Two sheets: the errors and warnings, one line each, and the overlapping ranges, one line per
 * conflict. Every value is a TEXT cell: a 19-digit range written as a number would lose its digits.
 */
public final class AddAnalysisReportWriter {

  static final String FINDINGS_SHEET = "Errori e avvisi";
  static final String OVERLAPS_SHEET = "Sovrapposizioni";

  private static final String ERROR = "Errore";
  private static final String WARNING = "Avviso";
  /** The only overlap that blocks: the BIN falls inside an existing range. Others are warnings. */
  private static final String BLOCKING_OVERLAP_CODE = "ADD-E12";

  private AddAnalysisReportWriter() {}

  /** The report as the bytes of an .xlsx file. */
  public static byte[] write(AddAnalysis analysis) {
    try (Workbook book = new XSSFWorkbook();
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      CellStyle header = headerStyle(book);
      writeFindings(book.createSheet(FINDINGS_SHEET), header, analysis);
      writeOverlaps(book.createSheet(OVERLAPS_SHEET), header, analysis);
      book.write(out);
      return out.toByteArray();
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot write the analysis report", e);
    }
  }

  private static void writeFindings(Sheet sheet, CellStyle header, AddAnalysis analysis) {
    writeHeader(sheet, header, "Tipo", "Codice", "Riga", "BIN", "Descrizione");
    int line = 1;
    for (FindingDto finding : nullSafe(analysis.getErrors())) {
      line = writeFinding(sheet, line, ERROR, finding);
    }
    for (FindingDto finding : nullSafe(analysis.getWarnings())) {
      line = writeFinding(sheet, line, WARNING, finding);
    }
    finish(sheet, 5);
  }

  private static int writeFinding(Sheet sheet, int line, String type, FindingDto finding) {
    put(sheet.createRow(line), type, finding.getCode(), finding.getRow(), finding.getBin(), finding.getMessage());
    return line + 1;
  }

  private static void writeOverlaps(Sheet sheet, CellStyle header, AddAnalysis analysis) {
    writeHeader(
        sheet, header, "Riga file", "Tipo", "BIN", "ABI", "Low range", "High range",
        "In conflitto con", "ABI in conflitto", "Low range in conflitto", "High range in conflitto");
    Set<Integer> blockingRows =
        nullSafe(analysis.getErrors()).stream()
            .filter(error -> BLOCKING_OVERLAP_CODE.equals(error.getCode()))
            .map(FindingDto::getRow)
            .collect(Collectors.toSet());
    int line = 1;
    for (OverlapDto overlap : nullSafe(analysis.getOverlaps())) {
      String type = blockingRows.contains(overlap.getRow()) ? ERROR : WARNING;
      for (OverlapDto.Conflict conflict : overlap.getConflicts()) {
        put(
            sheet.createRow(line++),
            overlap.getRow(), type, overlap.getBin(), overlap.getAbi(),
            overlap.getLowRange(), overlap.getHighRange(),
            conflictWith(conflict), conflict.getAbi(), conflict.getLowRange(), conflict.getHighRange());
      }
    }
    finish(sheet, 10);
  }

  private static String conflictWith(OverlapDto.Conflict conflict) {
    return "table".equals(conflict.getSource()) ? "Tabella" : "File (riga " + conflict.getFileRow() + ")";
  }

  // ---- layout ---------------------------------------------------------------------------------

  private static CellStyle headerStyle(Workbook book) {
    Font bold = book.createFont();
    bold.setBold(true);
    CellStyle style = book.createCellStyle();
    style.setFont(bold);
    return style;
  }

  private static void writeHeader(Sheet sheet, CellStyle style, String... titles) {
    Row row = sheet.createRow(0);
    for (int column = 0; column < titles.length; column++) {
      row.createCell(column).setCellValue(titles[column]);
      row.getCell(column).setCellStyle(style);
    }
  }

  /** Header always visible, filterable columns, widths that fit the content. */
  private static void finish(Sheet sheet, int columns) {
    sheet.createFreezePane(0, 1);
    sheet.setAutoFilter(
        new org.apache.poi.ss.util.CellRangeAddress(0, Math.max(sheet.getLastRowNum(), 1), 0, columns - 1));
    for (int column = 0; column < columns; column++) {
      sheet.autoSizeColumn(column);
    }
  }

  /** Every value is written as text; a null leaves the cell empty. */
  private static void put(Row row, Object... values) {
    for (int column = 0; column < values.length; column++) {
      if (values[column] != null) {
        row.createCell(column).setCellValue(String.valueOf(values[column]));
      }
    }
  }

  private static <T> List<T> nullSafe(List<T> list) {
    return list == null ? List.of() : list;
  }
}
