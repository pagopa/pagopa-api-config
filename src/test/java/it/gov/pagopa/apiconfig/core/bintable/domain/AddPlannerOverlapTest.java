package it.gov.pagopa.apiconfig.core.bintable.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The overlap data of a plan: it feeds the range chart of the UI. */
class AddPlannerOverlapTest {

  private static Map<String, String> fileRow(String bin, String abi, String low, String high) {
    return Map.of(
        "BIN", bin, "ABI", abi, "CIRCUIT", "VISA", "LOW_RANGE", low, "HIGH_RANGE", high,
        "PRODUCT_CATEGORY", "D");
  }

  private static Map<String, String> fileRow(String bin, String abi) {
    return fileRow(bin, abi, bin + "0".repeat(19 - bin.length()), bin + "9".repeat(19 - bin.length()));
  }

  private static Map<String, String> tableRow(String pk, String abi, String low, String high) {
    return Map.of(
        "PartitionKey", pk, "RowKey", pk, "ABI", abi, "ISSUER_ID", abi, "LOW_RANGE", low,
        "HIGH_RANGE", high, "CIRCUIT", "VISA", "PRODUCT_CATEGORY", "D", "PRODUCT_TYPE", "",
        "PRODUCT_CODE", "");
  }

  @Test
  void blockedRowReportsTheTableRowThatOwnsItsBin() {
    var table = List.of(tableRow("402360", "36081", "4023600000000000000", "4023609999999999999"));

    AddPlan plan = AddPlanner.plan(List.of(fileRow("402360", "07601")), table, false);

    assertEquals(1, plan.overlaps().size());
    Overlap overlap = plan.overlaps().get(0);
    assertEquals(2, overlap.row());
    assertEquals("4023600000000000000", overlap.paddedBin());
    assertEquals(1, overlap.conflicts().size());
    Overlap.Conflict conflict = overlap.conflicts().get(0);
    assertEquals("table", conflict.source());
    assertEquals("36081", conflict.abi());
    assertEquals("402360", conflict.partitionKey());
  }

  @Test
  void duplicateBinInTheFileReportsTheEarlierFileRow() {
    AddPlan plan =
        AddPlanner.plan(List.of(fileRow("402360", "07601"), fileRow("402360", "07601")), List.of(), false);

    Overlap overlap = plan.overlaps().get(0);
    assertEquals(3, overlap.row());
    assertEquals("file", overlap.conflicts().get(0).source());
    assertEquals(2, overlap.conflicts().get(0).fileRow());
  }

  @Test
  void warningOverlapListsTheRowsTouchedByTheRangeOfAFreeBin() {
    var table = List.of(tableRow("402360", "36081", "4023600000000000000", "4023609999999999999"));

    AddPlan plan = AddPlanner.plan(List.of(fileRow("4023", "07601")), table, false);

    assertTrue(plan.findings().stream().anyMatch(f -> "ADD-W02".equals(f.code())));
    assertEquals(1, plan.toInsert().size());
    assertEquals("36081", plan.overlaps().get(0).conflicts().get(0).abi());
  }

  @Test
  void rejectedFilesKeepTheirOverlapsSoTheUserCanSeeThem() {
    var table = List.of(tableRow("402360", "36081", "4023600000000000000", "4023609999999999999"));

    AddPlan plan =
        AddPlanner.plan(List.of(fileRow("402360", "07601"), fileRow("402361", "")), table, false);

    assertTrue(plan.hasErrors());
    assertTrue(plan.toInsert().isEmpty());
    assertEquals(1, plan.overlaps().size());
  }
}
