package it.gov.pagopa.apiconfig.core.bintable.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The plan of an add, end to end over {@link AddPlanner}: what is inserted, deleted and reported. */
class AddPlannerTest {

  // ---- helpers ------------------------------------------------------------------------------

  /** Row of the Excel with the range that covers the whole BIN (BIN padded with 0s / 9s). */
  private static Map<String, String> fileRow(String bin, String abi, String category) {
    Map<String, String> row = new LinkedHashMap<>();
    row.put("BIN", bin);
    row.put("ABI", abi);
    row.put("CIRCUIT", "VISA");
    row.put("LOW_RANGE", bin + "0".repeat(19 - bin.length()));
    row.put("HIGH_RANGE", bin + "9".repeat(19 - bin.length()));
    row.put("PRODUCT_CATEGORY", category);
    return row;
  }

  private static Map<String, String> fileRow(String bin, String abi) {
    return fileRow(bin, abi, "D - Debito");
  }

  /** A row whose BIN is not made of digits but whose ranges are fine, so only the BIN is reported. */
  private static Map<String, String> rowWithBadBin(String bin, String abi) {
    Map<String, String> row = fileRow("402360", abi);
    row.put("BIN", bin);
    return row;
  }

  /** Row of the table with the given key and range. */
  private static Map<String, String> tableRow(String pk, String abi, String low, String high) {
    Map<String, String> row = new LinkedHashMap<>();
    row.put("PartitionKey", pk);
    row.put("RowKey", pk);
    row.put("ISSUER_ID", abi);
    row.put("ABI", abi);
    row.put("CIRCUIT", "VISA");
    row.put("LOW_RANGE", low);
    row.put("HIGH_RANGE", high);
    row.put("PRODUCT_CATEGORY", "D");
    row.put("PRODUCT_TYPE", "");
    row.put("PRODUCT_CODE", "");
    return row;
  }

  /** Table row whose range covers the whole BIN. */
  private static Map<String, String> tableRow(String pk, String abi) {
    return tableRow(pk, abi, pk + "0".repeat(19 - pk.length()), pk + "9".repeat(19 - pk.length()));
  }

  private static List<String> errors(AddPlan plan) {
    return plan.findings().stream().filter(Finding::isError).map(f -> f.code() + "@" + f.row()).toList();
  }

  private static List<String> warnings(AddPlan plan) {
    return plan.findings().stream()
        .filter(f -> f.level() == Finding.Level.WARNING)
        .map(f -> f.code() + "@" + f.row())
        .toList();
  }

  private static List<String> keys(List<Map<String, String>> rows) {
    return rows.stream().map(r -> r.get("PartitionKey") + "/" + r.get("RowKey")).toList();
  }

  // ---- what gets inserted -------------------------------------------------------------------

  @Test
  void aValidRowBecomesAnEntityWithEveryColumnAsAString() {
    AddPlan plan = AddPlanner.plan(List.of(fileRow("402360", "07601")), List.of(), false);

    assertEquals(List.of(), errors(plan));
    assertEquals(List.of(), warnings(plan));
    assertEquals(List.of(2), plan.insertRows()); // line 1 is the header
    Map<String, String> entity = plan.toInsert().get(0);
    assertEquals("402360", entity.get("PartitionKey"));
    assertEquals("402360", entity.get("RowKey"));
    assertEquals("07601", entity.get("ISSUER_ID"));
    assertEquals("07601", entity.get("ABI"));
    assertEquals("D", entity.get("PRODUCT_CATEGORY")); // "D - Debito": only the text before the dash
    // optional columns missing from the file are written as "", never as null
    assertEquals("", entity.get("PRODUCT_TYPE"));
    assertEquals("", entity.get("PRODUCT_CODE"));
    assertTrue(plan.toDelete().isEmpty());
  }

  @Test
  void optionalColumnsOfTheFileAreCopiedWhenPresent() {
    Map<String, String> row = fileRow("402360", "07601");
    row.put("PRODUCT_TYPE", "2");
    row.put("PRODUCT_CODE", "N");

    AddPlan plan = AddPlanner.plan(List.of(row), List.of(), false);

    assertEquals("2", plan.toInsert().get(0).get("PRODUCT_TYPE"));
    assertEquals("N", plan.toInsert().get(0).get("PRODUCT_CODE"));
  }

  @Test
  void anUnknownOrEmptyCategoryIsOnlyAWarningAndIsStoredAsGiven() {
    AddPlan plan =
        AddPlanner.plan(
            List.of(fileRow("402362", "07601", "DEBIT"), fileRow("402363", "07601", "")), List.of(), false);

    assertEquals(List.of(), errors(plan));
    assertEquals(List.of("ADD-W01@2", "ADD-W01@3"), warnings(plan));
    assertEquals("DEBIT", plan.toInsert().get(0).get("PRODUCT_CATEGORY"));
    assertEquals("", plan.toInsert().get(1).get("PRODUCT_CATEGORY"));
  }

  @Test
  void binsEndingWithZeroOrNineAreAccepted() {
    AddPlan plan =
        AddPlanner.plan(
            List.of(fileRow("402360", "07601"), fileRow("402369", "07601"), fileRow("37", "07601"), fileRow("39", "07601")),
            List.of(),
            false);

    assertEquals(List.of(), errors(plan));
    assertEquals(List.of(2, 3, 4, 5), plan.insertRows());
  }

  @Test
  void anEmptyFilePlansNothing() {
    AddPlan plan = AddPlanner.plan(List.of(), List.of(tableRow("402360", "07601")), false);

    assertFalse(plan.hasErrors());
    assertTrue(plan.isNoop());
    assertEquals(List.of(), plan.findings());
  }

  // ---- a BIN that is already taken ----------------------------------------------------------

  @Test
  void binInsideTheRangeOfAnotherAbiIsBlockedWithoutTheUpdateHint() {
    AddPlan plan =
        AddPlanner.plan(List.of(fileRow("402360", "07601")), List.of(tableRow("402360", "36081")), false);

    assertEquals(List.of("ADD-E12@2"), errors(plan));
    assertFalse(plan.findings().get(0).message().contains("--update"), "another ABI: update would not help");
    assertTrue(plan.toInsert().isEmpty());
  }

  @Test
  void binInsideTheRangeOfTheSameAbiSuggestsUpdate() {
    AddPlan plan =
        AddPlanner.plan(List.of(fileRow("402360", "36081")), List.of(tableRow("402360", "36081")), false);

    assertEquals(List.of("ADD-E12@2"), errors(plan));
    assertTrue(plan.findings().get(0).message().contains("--update"));
  }

  @Test
  void aRowCannotRepeatAnEarlierRowOfTheSameFile() {
    AddPlan plan =
        AddPlanner.plan(List.of(fileRow("402360", "07601"), fileRow("402360", "07601")), List.of(), false);

    assertEquals(List.of("ADD-E12@3"), errors(plan));
    assertTrue(plan.findings().get(0).message().contains("row 2 of this file"));
    assertFalse(plan.findings().get(0).message().contains("--update"), "update does not fix a duplicate in the file");
  }

  @Test
  void anExistingKeyWithAnUnrelatedRangeIsE13() {
    // Same key as the file row, but the table range is elsewhere: the BIN is not inside it.
    var table = List.of(tableRow("402360", "36081", "9999990000000000000", "9999999999999999999"));

    AddPlan plan = AddPlanner.plan(List.of(fileRow("402360", "07601")), table, false);

    assertEquals(List.of("ADD-E13@2"), errors(plan));
  }

  @Test
  void aRangeTouchingOtherRowsIsOnlyAWarningAndTheRowIsInserted() {
    Map<String, String> row = fileRow("4023", "07601"); // covers 4023000... - 4023999...

    AddPlan plan = AddPlanner.plan(List.of(row), List.of(tableRow("402360", "36081")), false);

    assertEquals(List.of(), errors(plan));
    assertEquals(List.of("ADD-W02@2"), warnings(plan));
    assertEquals(List.of("4023/4023"), keys(plan.toInsert()));
  }

  // ---- update mode --------------------------------------------------------------------------

  @Test
  void updateReplacesEveryRowOfTheAbisInTheFile() {
    var table =
        List.of(tableRow("402360", "07601"), tableRow("402361", "07601"), tableRow("555555", "99999"));

    AddPlan plan = AddPlanner.plan(List.of(fileRow("402360", "07601")), table, true);

    assertEquals(List.of(), errors(plan));
    assertEquals(List.of("07601"), plan.abisReplaced());
    assertEquals(List.of("402360/402360", "402361/402361"), keys(plan.toDelete()));
    assertEquals(List.of("402360/402360"), keys(plan.toInsert())); // the BIN is free again after the delete
  }

  @Test
  void updateStillChecksTheRowsOfTheOtherAbis() {
    var table = List.of(tableRow("402360", "07601"), tableRow("555555", "99999"));

    AddPlan plan = AddPlanner.plan(List.of(fileRow("555555", "07601")), table, true);

    assertEquals(List.of("ADD-E12@2"), errors(plan));
    // a rejected file deletes nothing, even in update mode
    assertTrue(plan.toDelete().isEmpty());
    assertTrue(plan.abisReplaced().isEmpty());
  }

  // ---- atomic file and reporting ------------------------------------------------------------

  @Test
  void oneBadRowRejectsTheWholeFile() {
    AddPlan plan =
        AddPlanner.plan(
            List.of(fileRow("402360", "07601"), fileRow("402361", ""), fileRow("402362", "07601")),
            List.of(),
            false);

    assertEquals(List.of("ADD-E06@3"), errors(plan));
    assertTrue(plan.toInsert().isEmpty(), "the valid rows are not inserted either");
    assertTrue(plan.isNoop());
  }

  @Test
  void everyProblemIsReportedTogether() {
    AddPlan plan =
        AddPlanner.plan(
            List.of(rowWithBadBin("40236x", "07601"), fileRow("402361", ""), fileRow("402362", "07601")),
            List.of(tableRow("402362", "36081")),
            false);

    assertEquals(List.of("ADD-E04@2", "ADD-E06@3", "ADD-E12@4"), errors(plan));
  }

  @Test
  void aBlankBinLineIsSkippedButKeepsTheRowNumbers() {
    Map<String, String> blank = fileRow("", "");
    blank.put("LOW_RANGE", "");
    blank.put("HIGH_RANGE", "");

    AddPlan plan =
        AddPlanner.plan(List.of(fileRow("402360", "07601"), blank, rowWithBadBin("40236x", "07601")), List.of(), false);

    assertEquals(List.of("ADD-E04@4"), errors(plan)); // the third data row is line 4
  }

  @Test
  void aMissingRequiredColumnIsReportedOnceWithoutRow() {
    Map<String, String> row = fileRow("402360", "07601");
    row.remove("ABI");

    AddPlan plan = AddPlanner.plan(List.of(row), List.of(), false);

    assertEquals(List.of("ADD-E02@null"), errors(plan));
    assertTrue(plan.isNoop());
  }

  @Test
  void tableRowsWithMissingOrBrokenValuesNeverMatchAndNeverFail() {
    // Legacy rows: a range that is too short, a null, text, an empty RowKey.
    // key (402360, x): same PartitionKey as the file row but another RowKey, and a 16-digit range
    Map<String, String> legacyRow = tableRow("402360", "36081", "4023600000000000", "4023609999999999");
    legacyRow.put("RowKey", "x");
    var table =
        List.of(
            legacyRow,
            tableRow("111111", "1", "4023600000000000000", null),
            tableRow("222222", "2", "abc", "2222229999999999999"),
            tableRow("333333", "3"));
    table.get(3).put("RowKey", "");

    AddPlan plan = AddPlanner.plan(List.of(fileRow("402360", "07601")), table, false);

    assertEquals(List.of(), errors(plan));
    assertEquals(List.of("402360/402360"), keys(plan.toInsert()));
  }

  // ---- rows without a BIN -------------------------------------------------------------------

  @Test
  void updateNeverDeletesTheAbiOfARowWithoutBin() {
    Map<String, String> noBin = fileRow("", "22222");
    noBin.put("LOW_RANGE", "");
    noBin.put("HIGH_RANGE", "");
    AddPlan plan =
        AddPlanner.plan(
            List.of(fileRow("402360", "07601"), noBin),
            List.of(tableRow("600000", "22222")),
            true);
    assertEquals(List.of("ADD-E14@3"), errors(plan));
    assertTrue(plan.toDelete().isEmpty());
    assertTrue(plan.toInsert().isEmpty());
  }

  @Test
  void updateWarnsAboutTheDeletedRowsThatHaveNoBin() {
    Map<String, String> orphan = tableRow("500000", "07601");
    orphan.put("PartitionKey", "");
    orphan.put("RowKey", "orphan");
    AddPlan plan =
        AddPlanner.plan(
            List.of(fileRow("402360", "07601")),
            List.of(tableRow("402361", "07601"), orphan),
            true);
    assertEquals(List.of("ADD-W03@null"), warnings(plan));
    assertEquals(
        "--update deletes 1 row(s) with an empty BIN (PartitionKey). RowKey: orphan (ABI 07601)",
        plan.findings().get(0).message());
    assertEquals(2, plan.toDelete().size());
    assertFalse(plan.hasErrors());
  }

  @Test
  void theWarningOnRowsWithoutBinListsOnlyTheFirstFiveRowKeys() {
    List<Map<String, String>> current = new ArrayList<>();
    for (int i = 1; i <= 6; i++) {
      Map<String, String> orphan = tableRow("50000" + i, "07601");
      orphan.put("PartitionKey", "");
      orphan.put("RowKey", "orphan" + i);
      current.add(orphan);
    }
    String message =
        AddPlanner.plan(List.of(fileRow("402360", "07601")), current, true).findings().get(0).message();
    assertTrue(message.contains("6 row(s)"));
    assertTrue(message.endsWith("orphan5 (ABI 07601), ..."));
    assertFalse(message.contains("orphan6"));
  }

  @Test
  void noWarningOnRowsWithoutBinWithoutUpdateOrForOtherAbis() {
    Map<String, String> orphan = tableRow("500000", "99999");
    orphan.put("PartitionKey", "");
    Map<String, String> sameAbi = new LinkedHashMap<>(orphan);
    sameAbi.put("ABI", "07601");
    List<Map<String, String>> file = List.of(fileRow("402360", "07601"));
    assertFalse(warnings(AddPlanner.plan(file, List.of(orphan), true)).contains("ADD-W03@null"));
    assertFalse(warnings(AddPlanner.plan(file, List.of(sameAbi), false)).contains("ADD-W03@null"));
  }
}
