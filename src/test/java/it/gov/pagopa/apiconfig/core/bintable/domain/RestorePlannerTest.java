package it.gov.pagopa.apiconfig.core.bintable.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RestorePlannerTest {

  private static Map<String, String> row(String pk, String rk, String abi, String low, String high) {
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
    return row(bin, bin, abi, bin + "0".repeat(19 - bin.length()), bin + "9".repeat(19 - bin.length()));
  }

  private static List<String> codes(RestorePlan plan) {
    return plan.findings().stream().map(Finding::code).toList();
  }

  @Test
  void anIdenticalTableIsANoop() {
    RestorePlan plan = RestorePlanner.plan(List.of(plain("402360", "07601")), List.of(plain("402360", "07601")));

    assertTrue(plan.isNoop());
    assertEquals(1, plan.unchanged());
  }

  @Test
  void aRowOnlyInTheBackupIsInserted() {
    RestorePlan plan = RestorePlanner.plan(List.of(), List.of(plain("402360", "07601")));

    assertEquals(1, plan.toInsert().size());
    assertTrue(plan.toReplace().isEmpty() && plan.toDelete().isEmpty());
  }

  @Test
  void aRowOnlyInTheTableIsDeleted() {
    RestorePlan plan = RestorePlanner.plan(List.of(plain("402360", "07601")), List.of());

    assertEquals(1, plan.toDelete().size());
  }

  @Test
  void aDifferingRowIsReplacedWithTheBackupVersion() {
    RestorePlan plan = RestorePlanner.plan(List.of(plain("402360", "99999")), List.of(plain("402360", "07601")));

    assertEquals(1, plan.toReplace().size());
    assertEquals("07601", plan.toReplace().get(0).get("ABI"));
  }

  @Test
  void aRowMissingAPropertyIsRepaired() {
    Map<String, String> legacy = plain("402360", "07601");
    legacy.remove("PRODUCT_CODE"); // a row stored without the property (null in the table)

    RestorePlan plan = RestorePlanner.plan(List.of(legacy), List.of(plain("402360", "07601")));

    assertEquals(1, plan.toReplace().size());
    assertEquals(0, plan.unchanged());
  }

  @Test
  void unchangedRowsAreCountedNotWritten() {
    RestorePlan plan =
        RestorePlanner.plan(
            List.of(plain("402360", "07601"), plain("510000", "03069")),
            List.of(plain("402360", "07601"), plain("510000", "99999")));

    assertEquals(1, plan.unchanged());
    assertEquals(1, plan.toReplace().size());
  }

  @Test
  void impreciseRangesAreOneSummaryWarningRstW01() {
    List<Map<String, String>> backup = List.of(
        row("402360", "a", "1", "4023601000000000000", "4023609999999999999"),
        row("510000", "b", "1", "5100000000000000000", "5100008999999999999"),
        plain("535500", "1"));

    RestorePlan plan = RestorePlanner.plan(List.of(), backup);

    assertEquals(List.of("RST-W01"), codes(plan));
    assertTrue(plan.findings().get(0).message().startsWith("2 row(s)"));
    assertFalse(plan.hasErrors());
  }

  @Test
  void aRangeAboveLongMaxIsRstE04() {
    RestorePlan plan =
        RestorePlanner.plan(List.of(), List.of(row("999999", "999999", "1", "9999990000000000000", "9999999999999999999")));

    assertEquals(List.of("RST-E04"), codes(plan));
    assertTrue(plan.hasErrors());
  }

  @Test
  void aNonDigitPartitionKeyIsIgnoredByRstW01() {
    RestorePlan plan =
        RestorePlanner.plan(List.of(), List.of(row("abc", "abc", "1", "4023601000000000000", "4023609999999999999")));

    assertTrue(plan.findings().isEmpty());
  }
}
