package it.gov.pagopa.apiconfig.core.bintable.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.gov.pagopa.apiconfig.core.bintable.domain.ChangeSet.Operation;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ChangeSetPlannerTest {

  private static Map<String, String> tableRow(String pk, String rk, String abi, String low, String high) {
    Map<String, String> row = new LinkedHashMap<>();
    row.put("PartitionKey", pk);
    row.put("RowKey", rk);
    row.put("ABI", abi);
    row.put("ISSUER_ID", abi);
    row.put("CIRCUIT", "VISA");
    row.put("LOW_RANGE", low);
    row.put("HIGH_RANGE", high);
    row.put("PRODUCT_CATEGORY", "D");
    row.put("PRODUCT_TYPE", "");
    row.put("PRODUCT_CODE", "");
    return row;
  }

  private static Map<String, String> plain(String bin, String abi) {
    return tableRow(bin, bin, abi, bin + "0".repeat(19 - bin.length()), bin + "9".repeat(19 - bin.length()));
  }

  private static ChangeSet set(Operation... operations) {
    return new ChangeSet(List.of(operations));
  }

  private static Operation update(String pk, String rk, Map<String, String> values) {
    return new Operation("update", pk, rk, values);
  }

  private static Operation delete(String pk, String rk) {
    return new Operation("delete", pk, rk, Map.of());
  }

  private static Operation insert(String bin, String abi) {
    return new Operation(
        "insert", null, null,
        Map.of(
            "BIN", bin, "ABI", abi, "CIRCUIT", "VISA",
            "LOW_RANGE", bin + "0".repeat(19 - bin.length()), "HIGH_RANGE", bin + "9".repeat(19 - bin.length()),
            "PRODUCT_CATEGORY", "D - Debito"));
  }

  private static List<String> codes(ChangeSetPlan plan) {
    return plan.findings().stream().map(Finding::code).toList();
  }

  // ---- ROW-E01..E05 -------------------------------------------------------------------------

  @Test
  void anEmptyChangeSetIsRowE01() {
    assertEquals(List.of("ROW-E01"), codes(ChangeSetPlanner.plan(new ChangeSet(List.of()), List.of())));
  }

  @Test
  void anUnknownKindIsRowE01() {
    ChangeSetPlan plan = ChangeSetPlanner.plan(set(new Operation("upsert", "1", "1", Map.of())), List.of());

    assertEquals(List.of("ROW-E01"), codes(plan));
    assertEquals(1, plan.findings().get(0).row());
  }

  @Test
  void aValueOutsideTheSchemaIsRowE01() {
    ChangeSetPlan plan =
        ChangeSetPlanner.plan(
            set(update("402360", "402360", Map.of("COLOR", "red"))), List.of(plain("402360", "07601")));

    assertEquals(List.of("ROW-E01"), codes(plan));
  }

  @Test
  void anInsertWithoutABinIsRowE01() {
    ChangeSetPlan plan =
        ChangeSetPlanner.plan(set(new Operation("insert", null, null, Map.of("ABI", "1"))), List.of());

    assertEquals(List.of("ROW-E01"), codes(plan));
  }

  @Test
  void anUpdateOrDeleteOfAMissingRowIsRowE02() {
    List<Map<String, String>> table = List.of(plain("402360", "07601"));

    assertEquals(
        List.of("ROW-E02"),
        codes(ChangeSetPlanner.plan(set(update("999999", "999999", Map.of("CIRCUIT", "X"))), table)));
    assertEquals(List.of("ROW-E02"), codes(ChangeSetPlanner.plan(set(delete("999999", "999999")), table)));
  }

  @Test
  void changingAKeyIsRowE03() {
    ChangeSetPlan plan =
        ChangeSetPlanner.plan(
            set(update("402360", "402360", Map.of("PartitionKey", "402361"))), List.of(plain("402360", "07601")));

    assertEquals(List.of("ROW-E03"), codes(plan));
  }

  @Test
  void repeatingTheSameKeyInTheValuesIsNotAKeyChange() {
    ChangeSetPlan plan =
        ChangeSetPlanner.plan(
            set(update("402360", "402360", Map.of("PartitionKey", "402360", "CIRCUIT", "MASTERCARD"))),
            List.of(plain("402360", "07601")));

    assertTrue(plan.findings().isEmpty());
    assertEquals("MASTERCARD", plan.changes().get(0).after().get("CIRCUIT"));
  }

  @Test
  void anUpdateThatLeavesABadRangeIsRowE04() {
    List<Map<String, String>> table = List.of(plain("402360", "07601"));

    // not digits
    assertEquals(
        List.of("ROW-E04"),
        codes(ChangeSetPlanner.plan(set(update("402360", "402360", Map.of("LOW_RANGE", "40236x"))), table)));
    // empty
    assertEquals(
        List.of("ROW-E04"),
        codes(ChangeSetPlanner.plan(set(update("402360", "402360", Map.of("HIGH_RANGE", ""))), table)));
    // above Long.MAX
    assertEquals(
        List.of("ROW-E04"),
        codes(
            ChangeSetPlanner.plan(
                set(update("402360", "402360", Map.of("LOW_RANGE", "9999990000000000000", "HIGH_RANGE", "9999999999999999999"))),
                table)));
    // low above high
    assertEquals(
        List.of("ROW-E04"),
        codes(ChangeSetPlanner.plan(set(update("402360", "402360", Map.of("LOW_RANGE", "4023609999999999999", "HIGH_RANGE", "4023600000000000000"))), table)));
  }

  @Test
  void theSameRowTouchedTwiceIsRowE05() {
    List<Map<String, String>> table = List.of(plain("402360", "07601"));

    assertEquals(
        List.of("ROW-E05"),
        codes(
            ChangeSetPlanner.plan(
                set(update("402360", "402360", Map.of("CIRCUIT", "A")), delete("402360", "402360")), table)));
    // insert then update of the very same new row: one operation is enough
    assertEquals(
        List.of("ROW-E05"),
        codes(ChangeSetPlanner.plan(set(insert("510000", "03069"), update("510000", "510000", Map.of("CIRCUIT", "A"))), table)));
  }

  // ---- ROW-W01..W03 -------------------------------------------------------------------------

  @Test
  void changingARangeToSixteenCharactersIsRowW01() {
    ChangeSetPlan plan =
        ChangeSetPlanner.plan(
            set(update("402360", "402360", Map.of("LOW_RANGE", "4023600000000000"))), List.of(plain("402360", "07601")));

    assertEquals(List.of("ROW-W01"), codes(plan));
    assertFalse(plan.hasErrors());
    assertEquals(1, plan.changes().size());
  }

  @Test
  void changingARangeToOneMorePreciseThanTheBinIsRowW01() {
    ChangeSetPlan plan =
        ChangeSetPlanner.plan(
            set(update("402360", "402360", Map.of("LOW_RANGE", "4023601000000000000"))), List.of(plain("402360", "07601")));

    assertEquals(List.of("ROW-W01"), codes(plan));
  }

  @Test
  void touchingAnotherColumnOfALegacyRowRaisesNothing() {
    // a legacy row: 16-character low range and a high range more precise than its BIN
    Map<String, String> legacy = tableRow("402360", "402360", "07601", "4023600000000000", "4023608999999999999");

    ChangeSetPlan plan =
        ChangeSetPlanner.plan(set(update("402360", "402360", Map.of("CIRCUIT", "MASTERCARD"))), List.of(legacy));

    assertTrue(plan.findings().isEmpty());
    assertEquals("4023600000000000", plan.changes().get(0).after().get("LOW_RANGE")); // left as it was
  }

  @Test
  void anUpdateThatOverlapsAnotherAbiIsRowW02WithTheOverlap() {
    List<Map<String, String>> table = List.of(plain("402360", "07601"), plain("402361", "03069"));

    ChangeSetPlan plan =
        ChangeSetPlanner.plan(
            set(update("402361", "402361", Map.of("LOW_RANGE", "4023600000000000000"))), table);

    assertEquals(List.of("ROW-W02"), codes(plan));
    assertEquals(1, plan.overlaps().size());
    assertEquals("07601", plan.overlaps().get(0).conflicts().get(0).abi());
    assertEquals(1, plan.overlaps().get(0).row());
  }

  @Test
  void aDeleteThatLeavesTheBinUncoveredIsRowW03() {
    ChangeSetPlan plan = ChangeSetPlanner.plan(set(delete("402360", "402360")), List.of(plain("402360", "07601")));

    assertEquals(List.of("ROW-W03"), codes(plan));
    assertEquals(1, plan.changes().size());
  }

  @Test
  void aDeleteOfARowWhoseBinIsStillCoveredHasNoWarning() {
    List<Map<String, String>> table =
        List.of(plain("402360", "07601"), tableRow("40236", "40236", "07601", "4023600000000000000", "4023699999999999999"));

    assertTrue(ChangeSetPlanner.plan(set(delete("402360", "402360")), table).findings().isEmpty());
  }

  // ---- insert reuses the rules of add -------------------------------------------------------

  @Test
  void anInsertUsesTheRulesAndTheCodesOfAdd() {
    ChangeSetPlan plan = ChangeSetPlanner.plan(set(insert("402360", "03069")), List.of(plain("402360", "07601")));

    assertEquals(List.of("ADD-E12"), codes(plan));
    assertEquals(1, plan.findings().get(0).row()); // the operation number, not a spreadsheet line
    assertEquals(1, plan.overlaps().get(0).row());
  }

  @Test
  void anInsertBuildsTheSameEntityAsAdd() {
    Map<String, String> entity =
        ChangeSetPlanner.plan(set(insert("510000", "03069")), List.of()).changes().get(0).after();

    assertEquals("510000", entity.get("PartitionKey"));
    assertEquals("510000", entity.get("RowKey"));
    assertEquals("D", entity.get("PRODUCT_CATEGORY"));
    assertEquals("", entity.get("PRODUCT_CODE"));
  }

  @Test
  void operationsAreSimulatedInOrder() {
    // the row that owns the BIN is deleted first, so the insert that follows is allowed
    List<Map<String, String>> table =
        List.of(tableRow("40236", "40236", "07601", "4023600000000000000", "4023699999999999999"));

    ChangeSetPlan plan = ChangeSetPlanner.plan(set(delete("40236", "40236"), insert("402360", "03069")), table);

    assertFalse(plan.hasErrors());
    assertEquals(2, plan.changes().size());
  }

  // ---- shape of the result ------------------------------------------------------------------

  @Test
  void anUpdateIsNormalizedWithEverySchemaColumn() {
    Map<String, String> incomplete = plain("402360", "07601");
    incomplete.remove("PRODUCT_CODE"); // stored without the property

    Map<String, String> after =
        ChangeSetPlanner.plan(set(update("402360", "402360", Map.of("CIRCUIT", "MASTERCARD"))), List.of(incomplete))
            .changes()
            .get(0)
            .after();

    for (String column : RangeMath.SCHEMA_COLUMNS) {
      assertTrue(after.containsKey(column), column);
    }
    assertEquals("", after.get("PRODUCT_CODE"));
  }

  @Test
  void oneErrorRejectsTheWholeChangeSetAndEveryErrorIsReported() {
    ChangeSetPlan plan =
        ChangeSetPlanner.plan(
            set(insert("510000", "03069"), update("999999", "999999", Map.of("CIRCUIT", "X")), delete("888888", "888888")),
            List.of(plain("402360", "07601")));

    assertTrue(plan.hasErrors());
    assertEquals(List.of("ROW-E02", "ROW-E02"), codes(plan));
    assertTrue(plan.changes().isEmpty()); // atomic: the valid insert is not planned either
  }

  @Test
  void rowCodesAreInTheCatalogAndTheErrorsAreBlocking() {
    for (String code : List.of("ROW-E01", "ROW-E02", "ROW-E03", "ROW-E04", "ROW-E05", "ROW-W01", "ROW-W02", "ROW-W03")) {
      assertTrue(Checks.ALL_CHECKS.containsKey(code), code);
      assertEquals(code.contains("-E"), Checks.ALL_CHECKS.get(code).blocking(), code);
    }
  }
}
