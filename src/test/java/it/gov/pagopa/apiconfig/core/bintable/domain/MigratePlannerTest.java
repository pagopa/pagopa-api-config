package it.gov.pagopa.apiconfig.core.bintable.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MigratePlannerTest {

  private static Map<String, String> tableRow(String pk, String rk, String abi, String low, String high) {
    Map<String, String> row = new LinkedHashMap<>();
    row.put("PartitionKey", pk);
    row.put("RowKey", rk);
    row.put("ABI", abi);
    row.put("ISSUER_ID", abi);
    row.put("CIRCUIT", "VISA");
    row.put("LOW_RANGE", low);
    row.put("HIGH_RANGE", high);
    return row;
  }

  /** A plain row: key = BIN, ranges are the BIN padded with zeros / nines. */
  private static Map<String, String> plain(String bin, String abi) {
    return tableRow(bin, bin, abi, bin + "0".repeat(19 - bin.length()), bin + "9".repeat(19 - bin.length()));
  }

  private static Map<String, String> csv(String bin, String from, String to) {
    return Map.of("BIN", bin, "ABI_FROM", from, "ABI_TO", to);
  }

  private static List<String> codes(MigratePlan plan) {
    return plan.findings().stream().map(Finding::code).toList();
  }

  @Test
  void aBlankLineIsSkipped() {
    MigratePlan plan = MigratePlanner.plan(List.of(csv("", "", ""), csv("402360", "07601", "08000")), List.of(plain("402360", "07601")));

    assertEquals(1, plan.updates().size());
    assertEquals(3, plan.updates().get(0).row()); // line 3 of the file: blank line kept its number
    assertTrue(plan.findings().isEmpty());
  }

  @Test
  void anEmptyFieldIsMigE03() {
    MigratePlan plan = MigratePlanner.plan(List.of(csv("402360", "", "08000")), List.of(plain("402360", "07601")));

    assertEquals(List.of("MIG-E03"), codes(plan));
    assertEquals(2, plan.findings().get(0).row());
  }

  @Test
  void aNonDigitBinOrOneLongerThanEightIsMigE04() {
    MigratePlan plan =
        MigratePlanner.plan(List.of(csv("40236x", "1", "2"), csv("402360123", "1", "2")), List.of());

    assertEquals(List.of("MIG-E04", "MIG-E04"), codes(plan));
  }

  @Test
  void anUnknownBinIsMigW01AndNothingIsUpdated() {
    MigratePlan plan = MigratePlanner.plan(List.of(csv("999999", "07601", "08000")), List.of(plain("402360", "07601")));

    assertEquals(1, plan.notFound().size());
    assertEquals("999999", plan.notFound().get(0).bin());
    assertTrue(plan.updates().isEmpty());
    assertTrue(plan.isNoop());
  }

  @Test
  void aDifferentAbiIsMigW02AndZeroPaddingMatters() {
    MigratePlan plan = MigratePlanner.plan(List.of(csv("402360", "7601", "08000")), List.of(plain("402360", "07601")));

    assertEquals(1, plan.abiMismatches().size());
    assertEquals("07601", plan.abiMismatches().get(0).actualAbi());
    assertEquals("7601", plan.abiMismatches().get(0).expectedAbi());
    assertTrue(plan.updates().isEmpty());
  }

  @Test
  void aBinSharedByManyRowsUpdatesEveryRowWithAbiFromAndWarnsMigW03() {
    List<Map<String, String>> table =
        List.of(
            tableRow("402360", "a", "07601", "4023600000000000000", "4023609999999999999"),
            tableRow("402360", "b", "07601", "4023600000000000000", "4023609999999999999"),
            tableRow("402360", "c", "99999", "4023600000000000000", "4023609999999999999"));

    MigratePlan plan = MigratePlanner.plan(List.of(csv("402360", "07601", "08000")), table);

    assertEquals(List.of("a", "b"), plan.updates().stream().map(MigratePlan.Update::rowKey).toList());
    assertEquals(1, plan.abiMismatches().size()); // row c keeps its ABI and is listed
    assertTrue(codes(plan).contains("MIG-W03"));
    assertEquals(3, plan.multiRow().get(0).total());
    assertEquals(2, plan.multiRow().get(0).updated());
  }

  @Test
  void aBinOutsideTheRangeOfItsOwnRowIsMigW04() {
    MigratePlan plan =
        MigratePlanner.plan(
            List.of(csv("402360", "07601", "08000")),
            List.of(tableRow("402360", "402360", "07601", "5000000000000000000", "5999999999999999999")));

    assertEquals(1, plan.rangeEvents().size());
    assertFalse(plan.rangeEvents().get(0).sourceInRange());
    assertEquals(1, plan.updates().size()); // informative only
  }

  @Test
  void aBinAlsoCoveredByOtherRowsIsMigW04WithTheirAbis() {
    List<Map<String, String>> table =
        List.of(
            plain("402360", "07601"),
            tableRow("40236", "40236", "11111", "4023600000000000000", "4023699999999999999"));

    MigratePlan plan = MigratePlanner.plan(List.of(csv("402360", "07601", "08000")), table);

    assertEquals(1, plan.rangeEvents().size());
    assertTrue(plan.rangeEvents().get(0).sourceInRange());
    assertEquals("11111", plan.rangeEvents().get(0).additional().get(0).abi());
  }

  @Test
  void aRangeMorePreciseThanTheBinIsMigW05AndStillUpdated() {
    MigratePlan plan =
        MigratePlanner.plan(
            List.of(csv("402360", "07601", "08000")),
            List.of(tableRow("402360", "402360", "07601", "4023601000000000000", "4023609999999999999")));

    assertEquals(List.of("MIG-W05"), codes(plan));
    assertFalse(plan.hasErrors());
    assertEquals(1, plan.updates().size());
  }

  @Test
  void aLaterRowSeesTheEarlierUpdates() {
    MigratePlan plan =
        MigratePlanner.plan(
            List.of(csv("402360", "07601", "08000"), csv("402360", "08000", "09000")),
            List.of(plain("402360", "07601")));

    assertEquals(List.of("08000", "09000"), plan.updates().stream().map(MigratePlan.Update::abiTo).toList());
    assertTrue(plan.abiMismatches().isEmpty());
  }

  @Test
  void oneErrorRejectsTheWholeFileAndEveryErrorIsReported() {
    MigratePlan plan =
        MigratePlanner.plan(
            List.of(csv("402360", "07601", "08000"), csv("510000", "", "1"), csv("40x", "1", "2")),
            List.of(plain("402360", "07601"), plain("510000", "03069")));

    assertTrue(plan.hasErrors());
    assertEquals(List.of("MIG-E03", "MIG-E04"), codes(plan));
    assertTrue(plan.updates().isEmpty()); // atomic: even the valid row is not updated
  }

  @Test
  void anUpdateCarriesOnlyTheNewAbi() {
    MigratePlan.Update update =
        MigratePlanner.plan(List.of(csv("402360", "07601", "08000")), List.of(plain("402360", "07601")))
            .updates()
            .get(0);

    assertEquals("402360", update.partitionKey());
    assertEquals("402360", update.rowKey());
    assertEquals("07601", update.abiFrom());
    assertEquals("08000", update.abiTo());
  }
}
