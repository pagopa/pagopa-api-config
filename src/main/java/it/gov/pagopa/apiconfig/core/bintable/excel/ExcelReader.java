package it.gov.pagopa.apiconfig.core.bintable.excel;

import it.gov.pagopa.apiconfig.core.bintable.domain.AddPlanner;
import it.gov.pagopa.apiconfig.core.bintable.domain.CheckFailedException;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.FormulaError;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * Reads the PSP Excel of the BIN table keeping the real cell types. Port of {@code
 * read_excel_rows} of {@code binmgr/add.py}.
 *
 * <p>The cell TYPE matters: Excel stores numbers as floating point, so a numeric cell in {@code
 * BIN}, {@code ABI}, {@code LOW_RANGE} or {@code HIGH_RANGE} has already lost digits (4023609999999999999
 * becomes 4023610000000000000) and leading zeros (07601 becomes 7601). Such files are refused with
 * ADD-E03 and the operator must format the columns as Text.
 *
 * <p>Row {@code i} of the returned list is the spreadsheet line {@code i + 2} (header = line 1).
 */
public final class ExcelReader {

  /** Columns whose digits matter: they MUST be text cells. */
  private static final Set<String> TEXT_ONLY_COLUMNS =
      Set.of("BIN", "ABI", "LOW_RANGE", "HIGH_RANGE");

  private static final int MAX_LISTED_PROBLEMS = 10;

  private ExcelReader() {}

  /**
   * @return one map per spreadsheet line below the header, every map holding every header column
   *     ({@code ""} for blank cells)
   * @throws CheckFailedException ADD-E01 (unreadable file), ADD-E02 (missing column), ADD-E03
   *     (numeric cells where text is required)
   */
  public static List<Map<String, String>> read(InputStream xlsx) {
    try (XSSFWorkbook workbook = new XSSFWorkbook(xlsx)) {
      if (workbook.getNumberOfSheets() == 0) {
        throw new CheckFailedException("ADD-E01", "The Excel file has no sheets");
      }
      return readSheet(workbook.getSheetAt(0));
    } catch (CheckFailedException e) {
      throw e;
    } catch (IOException | RuntimeException e) {
      // Not a zip/OOXML file, empty stream, corrupt package... never leak a stack trace.
      throw new CheckFailedException("ADD-E01", "The file is not a readable .xlsx Excel file");
    }
  }

  private static List<Map<String, String>> readSheet(Sheet sheet) {
    DataFormatter formatter = new DataFormatter();
    Map<Integer, String> header = readHeader(sheet.getRow(0), formatter);

    List<String> missing =
        AddPlanner.ADD_COLUMNS.stream().filter(name -> !header.containsValue(name)).toList();
    if (!missing.isEmpty()) {
      throw new CheckFailedException(
          "ADD-E02", "Missing required column(s): " + String.join(", ", missing));
    }

    List<Map<String, String>> rows = new ArrayList<>();
    List<String> problems = new ArrayList<>();
    for (int rowIndex = 1; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
      Row sheetRow = sheet.getRow(rowIndex); // null for a line that does not exist: stays blank
      Map<String, String> row = new LinkedHashMap<>();
      List<String> numericColumns = new ArrayList<>();
      for (Map.Entry<Integer, String> column : header.entrySet()) {
        Cell cell = sheetRow == null ? null : sheetRow.getCell(column.getKey());
        String name = column.getValue();
        if (isTextOnlyViolation(cell, name)) {
          numericColumns.add(name);
          row.put(name, "");
        } else {
          row.put(name, valueOf(cell, formatter));
        }
      }
      if (!numericColumns.isEmpty()) {
        problems.add("row " + (rowIndex + 1) + ": " + String.join(", ", numericColumns));
      }
      rows.add(row);
    }

    if (!problems.isEmpty()) {
      String listed = String.join("; ", problems.subList(0, Math.min(problems.size(), MAX_LISTED_PROBLEMS)));
      throw new CheckFailedException(
          "ADD-E03",
          "Numeric cells found where text is required: " + listed
              + ". Excel stores numbers as floats and loses digits (and leading zeros): format"
              + " these columns as Text and re-enter the values."
              + (problems.size() > MAX_LISTED_PROBLEMS ? " ..." : ""));
    }
    return rows;
  }

  /** Column index to header name; blank and duplicated header cells are ignored. */
  private static Map<Integer, String> readHeader(Row headerRow, DataFormatter formatter) {
    Map<Integer, String> header = new LinkedHashMap<>();
    if (headerRow == null) {
      return header;
    }
    for (Cell cell : headerRow) {
      String name = formatter.formatCellValue(cell);
      if (!name.isEmpty() && !header.containsValue(name)) {
        header.put(cell.getColumnIndex(), name);
      }
    }
    return header;
  }

  /** A numeric, date or boolean cell in a column that must be text. */
  private static boolean isTextOnlyViolation(Cell cell, String column) {
    if (cell == null || !TEXT_ONLY_COLUMNS.contains(column)) {
      return false;
    }
    CellType type = effectiveType(cell);
    return type == CellType.NUMERIC || type == CellType.BOOLEAN;
  }

  /** Formula cells are judged by the type of their stored result. */
  private static CellType effectiveType(Cell cell) {
    return cell.getCellType() == CellType.FORMULA
        ? cell.getCachedFormulaResultType()
        : cell.getCellType();
  }

  private static String valueOf(Cell cell, DataFormatter formatter) {
    if (cell == null) {
      return "";
    }
    switch (effectiveType(cell)) {
      case STRING:
        return cell.getStringCellValue().trim(); // also right for formulas: cached string result
      case NUMERIC:
        return numericText(cell, formatter);
      case BOOLEAN:
        // Same text pandas/Python gives for a boolean cell.
        return cell.getBooleanCellValue() ? "True" : "False";
      case ERROR:
        return FormulaError.forInt(cell.getErrorCellValue()).getString();
      default:
        return ""; // blank
    }
  }

  /** A whole number is written without decimals ("2", not "2.0"); dates keep Excel's own text. */
  private static String numericText(Cell cell, DataFormatter formatter) {
    if (DateUtil.isCellDateFormatted(cell)) {
      return formatter.formatCellValue(cell).trim();
    }
    double number = cell.getNumericCellValue();
    if (number == Math.rint(number) && !Double.isInfinite(number)) {
      return BigDecimal.valueOf(number).toBigInteger().toString();
    }
    return BigDecimal.valueOf(number).toPlainString();
  }
}
