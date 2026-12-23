package it.gov.pagopa.apiconfig.core.bintable.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Catalog of the checks of {@code add} (ADD-), {@code migrate} (MIG-), {@code restore} (RST-) and the manual changes (ROW-),
 * ported from {@code binmgr/checks.py}. Codes are shown to the user as {@code [ADD-E08]} and keep
 * the same code as in {@code scripts/README.md} of afm-calculator. {@code E} = blocking, {@code W} =
 * warning.
 */
public final class Checks {

  public record Check(String code, boolean blocking, String description) {}

  public static final Map<String, Check> ADD_CHECKS =
      catalog(
          check("ADD-E01", "The file cannot be read or is not a valid Excel file"),
          check("ADD-E02", "A required column is missing"),
          check(
              "ADD-E03",
              "A numeric cell is found in BIN, ABI, LOW_RANGE or HIGH_RANGE (must be text)"),
          check("ADD-E04", "BIN is not made of digits only"),
          check("ADD-E05", "BIN is longer than 8 digits"),
          check("ADD-E06", "ABI is empty"),
          check("ADD-E07", "LOW_RANGE or HIGH_RANGE is empty or not made of digits only"),
          check("ADD-E08", "LOW_RANGE or HIGH_RANGE is not exactly 19 characters long"),
          check("ADD-E09", "LOW_RANGE or HIGH_RANGE is above Java Long.MAX_VALUE"),
          check("ADD-E10", "LOW_RANGE is greater than HIGH_RANGE"),
          check(
              "ADD-E11",
              "LOW_RANGE or HIGH_RANGE has more significant digits than the BIN is long"),
          check(
              "ADD-E12",
              "The BIN is already inside an existing range (table or earlier row of the file)"),
          check(
              "ADD-E13",
              "A row with the same key (PartitionKey and RowKey equal to the BIN) already exists"),
          check("ADD-E14", "BIN is empty on a row that has an ABI or a range"),
          check("ADD-W01", "PRODUCT_CATEGORY is not one of P, C, D, R"),
          check("ADD-W02", "The range of a new row overlaps rows of other ABIs"),
          check("ADD-W03", "An update deletes rows of the table that have an empty BIN (PartitionKey)"));

  public static final Map<String, Check> MIGRATE_CHECKS =
      catalog(
          check("MIG-E01", "The CSV cannot be read"),
          check("MIG-E02", "A required column (BIN, ABI_FROM, ABI_TO) is missing"),
          check("MIG-E03", "BIN, ABI_FROM or ABI_TO is empty"),
          check("MIG-E04", "BIN is not made of digits only, or is longer than 8 digits"),
          check("MIG-W01", "The BIN is not in the table: nothing to update"),
          check("MIG-W02", "The ABI of the row is not ABI_FROM: the row is left untouched"),
          check("MIG-W03", "The BIN is shared by several rows: every row with ABI_FROM is updated"),
          check(
              "MIG-W04",
              "The BIN is outside the range of the row being updated, or also covered by the range"
                  + " of other rows"),
          check(
              "MIG-W05",
              "A range of the row is more precise than the BIN (digits after len(BIN) are not"
                  + " padding)"));

  public static final Map<String, Check> RESTORE_CHECKS =
      catalog(
          check("RST-E01", "No backup with the given name"),
          check(
              "RST-E02",
              "The backup does not match the sha256 or the row count stored when it was taken"),
          check(
              "RST-E03",
              "The backup cannot be downloaded or is malformed (encoding, header, duplicate keys)"),
          check("RST-E04", "A range of the backup is above Java Long.MAX_VALUE"),
          check(
              "RST-W01", "Rows of the backup have ranges more precise than their BIN (the PartitionKey)"),
          check(
              "RST-W02",
              "The backup has no integrity metadata: the sha256 and row count check is skipped"));

  public static final Map<String, Check> ROW_CHECKS =
      catalog(
          check("ROW-E01", "The change set or one of its operations is malformed"),
          check("ROW-E02", "An update or delete targets a row that does not exist"),
          check("ROW-E03", "An update changes the PartitionKey or the RowKey"),
          check(
              "ROW-E04",
              "An update leaves a range empty, not numeric, above Java Long.MAX_VALUE or with LOW_RANGE"
                  + " greater than HIGH_RANGE"),
          check("ROW-E05", "The same row is touched by more than one operation"),
          check(
              "ROW-W01",
              "An update sets a range that is not 19 characters long or is more precise than the BIN"),
          check("ROW-W02", "An update makes the range overlap rows of other ABIs"),
          check("ROW-W03", "A delete leaves the BIN not covered by any row"));

  public static final Map<String, Check> ALL_CHECKS =
      merge(ADD_CHECKS, MIGRATE_CHECKS, RESTORE_CHECKS, ROW_CHECKS);

  private Checks() {}

  // The letter after the dash tells blocking (E) from non blocking (W), as in the README.
  private static Check check(String code, String description) {
    return new Check(code, code.contains("-E"), description);
  }

  private static Map<String, Check> catalog(Check... checks) {
    Map<String, Check> byCode = new LinkedHashMap<>();
    for (Check check : checks) {
      byCode.put(check.code(), check);
    }
    return Collections.unmodifiableMap(byCode);
  }

  @SafeVarargs
  private static Map<String, Check> merge(Map<String, Check>... catalogs) {
    Map<String, Check> all = new LinkedHashMap<>();
    for (Map<String, Check> catalog : catalogs) {
      all.putAll(catalog);
    }
    return Collections.unmodifiableMap(all);
  }
}
