package it.gov.pagopa.apiconfig.core.bintable.domain;

import it.gov.pagopa.apiconfig.core.bintable.domain.Finding.Level;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Decides what {@code migrate} would do: move BINs from one ABI to another, one table row at a
 * time. Port of {@code plan_migrate} of {@code binmgr/migrate.py}. Pure: it works on a snapshot of
 * the table and only the {@code ABI} property of a row ever changes.
 */
public final class MigratePlanner {

  private MigratePlanner() {}

  /**
   * @param rows rows of the CSV as read by the reader (line = index + 2)
   * @param current snapshot of the table
   */
  public static MigratePlan plan(List<Map<String, String>> rows, List<Map<String, String>> current) {
    MigratePlan plan = new MigratePlan();
    // Updates are applied to this working copy in file order, so a row sees the rows before it,
    // exactly as the real run does.
    List<Map<String, String>> working = new ArrayList<>();
    current.forEach(entity -> working.add(new LinkedHashMap<>(entity)));

    for (int index = 0; index < rows.size(); index++) {
      Map<String, String> row = rows.get(index);
      int line = index + 2;
      String bin = AddValidator.text(row, "BIN");
      String abiFrom = AddValidator.text(row, "ABI_FROM");
      String abiTo = AddValidator.text(row, "ABI_TO");
      if (bin.isEmpty() && abiFrom.isEmpty() && abiTo.isEmpty()) {
        continue; // completely blank line
      }
      if (bin.isEmpty() || abiFrom.isEmpty() || abiTo.isEmpty()) {
        plan.addFinding(
            new Finding(
                Level.ERROR,
                line,
                "BIN, ABI_FROM and ABI_TO are mandatory (BIN '" + bin + "', ABI_FROM '" + abiFrom
                    + "', ABI_TO '" + abiTo + "')",
                "MIG-E03"));
        continue;
      }
      if (!AddValidator.isDigits(bin) || bin.length() > AddValidator.MAX_BIN_LENGTH) {
        plan.addFinding(
            new Finding(
                Level.ERROR,
                line,
                "BIN '" + bin + "' must be digits only (max " + AddValidator.MAX_BIN_LENGTH + ")",
                "MIG-E04"));
        continue;
      }

      // PartitionKey is NOT unique (a BIN may have many rows): every row of the BIN is considered.
      List<Map<String, String>> sources =
          working.stream().filter(e -> bin.equals(e.get("PartitionKey"))).toList();
      if (sources.isEmpty()) {
        plan.addNotFound(new MigratePlan.NotFound(bin, abiFrom, line));
        continue;
      }

      int updated = 0;
      for (Map<String, String> source : sources) {
        String actualAbi = AddValidator.text(source, "ABI");
        if (!actualAbi.equals(abiFrom)) {
          plan.addAbiMismatch(
              new MigratePlan.AbiMismatch(
                  bin, abiFrom, actualAbi, source.get("PartitionKey"), source.get("RowKey"), line));
          continue;
        }
        addRangeEvent(plan, working, source, bin);
        warnIfImprecise(plan, source, bin, line);

        plan.addUpdate(
            new MigratePlan.Update(bin, source.get("PartitionKey"), source.get("RowKey"), abiFrom, abiTo, line));
        source.put("ABI", abiTo);
        updated++;
      }

      if (sources.size() > 1) {
        // Several rows share the PartitionKey: all are processed, but the operator must know.
        plan.addMultiRow(new MigratePlan.MultiRow(bin, sources.size(), updated));
        plan.addFinding(
            new Finding(
                Level.WARNING,
                line,
                "BIN " + bin + " is shared by " + sources.size() + " rows: " + updated
                    + " row(s) with ABI " + abiFrom + " updated",
                "MIG-W03"));
      }
    }

    if (plan.hasErrors()) {
      plan.rejectFile(); // atomic file: one bad row and nothing is done
    }
    sortFindings(plan);
    return plan;
  }

  /** MIG-W04, informative: is the BIN inside the range of the row being updated, and who else covers it? */
  private static void addRangeEvent(
      MigratePlan plan, List<Map<String, String>> working, Map<String, String> source, String bin) {
    String padded = RangeMath.padBin(bin);
    List<Map<String, String>> containing =
        working.stream().filter(e -> RangeMath.rangeContains(e, padded)).toList();
    boolean sourceInRange = containing.stream().anyMatch(e -> Rows.sameKey(e, source));
    List<MigratePlan.RowSummary> additional =
        containing.stream().filter(e -> !Rows.sameKey(e, source)).map(MigratePlanner::summary).toList();
    if (!sourceInRange || !additional.isEmpty()) {
      plan.addRangeEvent(new MigratePlan.RangeEvent(bin, padded, summary(source), sourceInRange, additional));
    }
  }

  /** MIG-W05: same rule as ADD-E11, but here only a warning (legacy rows have such ranges). */
  private static void warnIfImprecise(MigratePlan plan, Map<String, String> source, String bin, int line) {
    String low = AddValidator.text(source, "LOW_RANGE");
    String high = AddValidator.text(source, "HIGH_RANGE");
    if (!AddValidator.isDigits(low) || !AddValidator.isDigits(high)) {
      return;
    }
    String paddedLow = RangeMath.padLow(low);
    String paddedHigh = RangeMath.padHigh(high);
    for (String column : RangeMath.columnsMorePreciseThanBin(bin, paddedLow, paddedHigh)) {
      boolean isLow = column.equals("LOW_RANGE");
      plan.addFinding(
          new Finding(
              Level.WARNING,
              line,
              AddValidator.precisionMessage(bin, column, isLow ? paddedLow : paddedHigh, isLow ? "0" : "9"),
              "MIG-W05"));
    }
  }

  private static MigratePlan.RowSummary summary(Map<String, String> row) {
    return new MigratePlan.RowSummary(
        row.getOrDefault("PartitionKey", ""),
        row.getOrDefault("RowKey", ""),
        row.getOrDefault("LOW_RANGE", ""),
        row.getOrDefault("HIGH_RANGE", ""),
        row.getOrDefault("ABI", ""));
  }

  private static void sortFindings(MigratePlan plan) {
    // Not worth a mutable view: findings are few, rebuild them in order (stable sort, rows without a
    // line first), like the add plan.
    List<Finding> sorted = new ArrayList<>(plan.findings());
    sorted.sort(
        Comparator.comparing((Finding f) -> f.row() != null)
            .thenComparingInt(f -> f.row() == null ? 0 : f.row()));
    plan.replaceFindings(sorted);
  }
}
