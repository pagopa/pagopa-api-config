package it.gov.pagopa.apiconfig.core.bintable.domain;

import it.gov.pagopa.apiconfig.core.bintable.domain.Finding.Level;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Syntactic checks on the rows read from the {@code add} input file, ported from {@code
 * binmgr/validation.py}. Pure functions: they never look at the table.
 *
 * <p>Row numbers are {@code index + 2} so they match the line in Excel (the header is line 1).
 * Rows whose BIN is blank are skipped by the value checks without shifting the row numbers; {@link
 * #checkBinColumns} rejects the ones that carry data.
 */
public final class AddValidator {

  public static final int MAX_BIN_LENGTH = 8;

  private AddValidator() {}

  /** One error listing every required column that is missing. */
  public static List<Finding> requireColumns(
      Collection<String> present, List<String> required, String code) {
    List<String> missing = required.stream().filter(name -> !present.contains(name)).toList();
    if (missing.isEmpty()) {
      return List.of();
    }
    return List.of(
        new Finding(
            Level.ERROR, null, "Missing required column(s): " + String.join(", ", missing), code));
  }

  /**
   * BIN: digits only and at most 8 of them (E04, E05). ABI: not empty (E06). No BIN on a row with
   * data (E14).
   */
  public static List<Finding> checkBinColumns(List<Map<String, String>> rows) {
    List<Finding> findings = new ArrayList<>();
    for (int index = 0; index < rows.size(); index++) {
      Map<String, String> row = rows.get(index);
      String bin = text(row, "BIN");
      int line = index + 2;
      if (bin.isEmpty()) {
        // A blank spreadsheet line is fine; a line with data and no BIN is not. Its ABI would still
        // count for update, deleting every row of that ABI without inserting anything.
        List<String> filled =
            Stream.of("ABI", "LOW_RANGE", "HIGH_RANGE")
                .filter(column -> !text(row, column).isEmpty())
                .toList();
        if (!filled.isEmpty()) {
          findings.add(
              error(line, "BIN is empty but " + String.join(", ", filled) + " is filled", "ADD-E14"));
        }
        continue;
      }
      if (!isDigits(bin)) {
        findings.add(error(line, "BIN '" + bin + "' is not a plain digit string", "ADD-E04"));
      } else if (bin.length() > MAX_BIN_LENGTH) {
        findings.add(
            error(
                line,
                "BIN '" + bin + "' has " + bin.length() + " digits (max " + MAX_BIN_LENGTH + ")",
                "ADD-E05"));
      }
      if (text(row, "ABI").isEmpty()) {
        findings.add(error(line, "ABI is empty", "ADD-E06"));
      }
    }
    return findings;
  }

  /**
   * Validates LOW/HIGH range values of every row; all findings are errors.
   *
   * <p>Each value must be digits only (E07: {@code 402360.0} or {@code 4.0236e+18} are refused),
   * exactly 19 characters long (E08: ranges are never padded for you) and not above Java's
   * Long.MAX_VALUE (E09: afm-calculator parses ranges as long, so one bigger value breaks the load
   * of the whole table). Then LOW must not be greater than HIGH (E10).
   *
   * @param skipIfEmpty column whose blank rows are ignored (e.g. {@code BIN}), or {@code null}
   */
  public static List<Finding> checkRangeColumns(
      List<Map<String, String>> rows, String lowCol, String highCol, String skipIfEmpty) {
    List<Finding> findings = new ArrayList<>();
    for (int index = 0; index < rows.size(); index++) {
      Map<String, String> row = rows.get(index);
      int line = index + 2;
      if (skipIfEmpty != null && text(row, skipIfEmpty).isEmpty()) {
        continue;
      }
      boolean rowOk = true;
      for (String column : List.of(lowCol, highCol)) {
        String value = text(row, column);
        if (value.isEmpty() || !isDigits(value)) {
          String detail =
              value.isEmpty()
                  ? "is empty"
                  : "'" + value + "' is not a plain digit string (numeric Excel cell? format it as text)";
          findings.add(error(line, column + " " + detail, "ADD-E07"));
          rowOk = false;
        } else if (value.length() != RangeMath.RANGE_LENGTH) {
          findings.add(
              error(
                  line,
                  column + " '" + value + "' has " + value.length()
                      + " characters: it must have exactly " + RangeMath.RANGE_LENGTH,
                  "ADD-E08"));
          rowOk = false;
        } else if (!RangeMath.fitsInLong(value)) {
          findings.add(
              error(
                  line,
                  column + " '" + value + "' is above Java Long.MAX_VALUE (" + RangeMath.LONG_MAX
                      + "): afm-calculator parses ranges as long and could not load the table",
                  "ADD-E09"));
          rowOk = false;
        }
      }
      if (rowOk && new BigInteger(text(row, lowCol)).compareTo(new BigInteger(text(row, highCol))) > 0) {
        findings.add(error(line, lowCol + " is greater than " + highCol, "ADD-E10"));
      }
    }
    return findings;
  }

  /**
   * E11: the ranges must not be more precise than the BIN (see {@link
   * RangeMath#columnsMorePreciseThanBin}). Rows whose BIN or ranges are already invalid are
   * skipped: they have their own finding.
   */
  public static List<Finding> checkRangePrecision(List<Map<String, String>> rows) {
    List<Finding> findings = new ArrayList<>();
    for (int index = 0; index < rows.size(); index++) {
      Map<String, String> row = rows.get(index);
      String bin = text(row, "BIN");
      if (bin.isEmpty() || !isDigits(bin) || bin.length() > MAX_BIN_LENGTH) {
        continue;
      }
      String low = text(row, "LOW_RANGE");
      String high = text(row, "HIGH_RANGE");
      if (!isWellFormedRange(low) || !isWellFormedRange(high)) {
        continue;
      }
      for (String column : RangeMath.columnsMorePreciseThanBin(bin, low, high)) {
        boolean isLow = column.equals("LOW_RANGE");
        findings.add(
            error(
                index + 2,
                precisionMessage(bin, column, isLow ? low : high, isLow ? "0" : "9"),
                "ADD-E11"));
      }
    }
    return findings;
  }

  /** Wording shared by the blocking check of add and the warnings of migrate/restore. */
  public static String precisionMessage(String bin, String column, String value, String padding) {
    return column + " " + value + " is more precise than BIN " + bin + ": after its first "
        + bin.length() + " digit(s) only '" + padding + "' is allowed (padding)";
  }

  /** Trimmed value of a column, {@code ""} when the column or its value is missing. */
  static String text(Map<String, String> row, String column) {
    String value = row.get(column);
    return value == null ? "" : value.trim();
  }

  static boolean isDigits(String value) {
    return RangeMath.toNumber(value).isPresent() && !value.isEmpty();
  }

  private static boolean isWellFormedRange(String value) {
    return isDigits(value) && value.length() == RangeMath.RANGE_LENGTH;
  }

  private static Finding error(int line, String message, String code) {
    return new Finding(Level.ERROR, line, message, code);
  }
}
