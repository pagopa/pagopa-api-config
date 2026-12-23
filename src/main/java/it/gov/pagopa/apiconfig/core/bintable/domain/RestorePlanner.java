package it.gov.pagopa.apiconfig.core.bintable.domain;

import it.gov.pagopa.apiconfig.core.bintable.domain.Finding.Level;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Compares the table with a backup. Port of {@code compute_restore_diff}, {@code summarize_warnings}
 * and {@code check_long_limit} of {@code binmgr/restore.py}.
 *
 * <p>Why a diff and not "delete everything, then import": the end state is the same, but the table
 * is never empty (afm-calculator may reload its cache at any time), only the rows that really
 * differ are written, and an interrupted restore can simply be run again.
 *
 * <p>The checks of {@code add} are NOT applied: production holds rows that would fail them, and
 * the restore must bring them back exactly as they were.
 */
public final class RestorePlanner {

  private static final int MAX_EXAMPLES = 5;

  private RestorePlanner() {}

  /**
   * @param current the RAW snapshot (a row lacking a schema column stays incomplete)
   * @param backupRows the rows of the backup, normalized (every schema column present)
   */
  public static RestorePlan plan(List<Map<String, String>> current, List<Map<String, String>> backupRows) {
    RestorePlan plan = new RestorePlan();
    Map<List<String>, Map<String, String>> table = byKey(current);
    Map<List<String>, Map<String, String>> target = byKey(backupRows);

    for (Map.Entry<List<String>, Map<String, String>> entry : target.entrySet()) {
      Map<String, String> have = table.get(entry.getKey());
      if (have == null) {
        plan.addToInsert(entry.getValue());
      } else if (!have.equals(entry.getValue())) {
        // A raw row that lacks a property differs from its backup version: it is rewritten, so a
        // restore also repairs rows with missing (null) properties.
        plan.addToReplace(entry.getValue());
      } else {
        plan.countUnchanged();
      }
    }
    table.forEach(
        (key, have) -> {
          if (!target.containsKey(key)) {
            plan.addToDelete(have);
          }
        });

    summarizeImpreciseRanges(plan, backupRows);
    checkLongLimit(plan, backupRows);
    return plan;
  }

  /** RST-W01: one warning with a count, because legacy data has ~1800 such rows. */
  private static void summarizeImpreciseRanges(RestorePlan plan, List<Map<String, String>> backupRows) {
    List<Map<String, String>> offenders = new ArrayList<>();
    for (Map<String, String> row : backupRows) {
      String bin = AddValidator.text(row, "PartitionKey");
      String low = AddValidator.text(row, "LOW_RANGE");
      String high = AddValidator.text(row, "HIGH_RANGE");
      if (!AddValidator.isDigits(bin) || !AddValidator.isDigits(low) || !AddValidator.isDigits(high)) {
        continue; // a row with a non numeric key is not a BIN row: ignored
      }
      if (!RangeMath.columnsMorePreciseThanBin(bin, RangeMath.padLow(low), RangeMath.padHigh(high)).isEmpty()) {
        offenders.add(row);
      }
    }
    if (!offenders.isEmpty()) {
      plan.addFinding(
          new Finding(
              Level.WARNING,
              null,
              offenders.size() + " row(s) of the backup have a range more precise than their BIN, so AFM"
                  + " can never match them (digits after the first len(BIN) ones must be padding)."
                  + " Examples: " + examples(offenders),
              "RST-W01"));
    }
  }

  /**
   * RST-E04, blocking: afm-calculator parses the ranges as long, so a bigger value would put the
   * table in a state the calculator cannot load. One summarized finding.
   */
  private static void checkLongLimit(RestorePlan plan, List<Map<String, String>> backupRows) {
    List<Map<String, String>> offenders =
        backupRows.stream()
            .filter(row -> aboveLongMax(row.get("LOW_RANGE")) || aboveLongMax(row.get("HIGH_RANGE")))
            .toList();
    if (!offenders.isEmpty()) {
      plan.addFinding(
          new Finding(
              Level.ERROR,
              null,
              offenders.size() + " row(s) of the backup have a range above Java Long.MAX_VALUE ("
                  + RangeMath.LONG_MAX + "): afm-calculator could not load the table. Examples: "
                  + examples(offenders),
              "RST-E04"));
    }
  }

  private static boolean aboveLongMax(String value) {
    return RangeMath.toNumber(value).map(number -> number.compareTo(RangeMath.LONG_MAX) > 0).orElse(false);
  }

  private static String examples(List<Map<String, String>> rows) {
    return String.join(
        ", ",
        rows.stream()
            .limit(MAX_EXAMPLES)
            .map(row -> row.getOrDefault("PartitionKey", "") + "/" + row.getOrDefault("RowKey", ""))
            .toList());
  }

  private static Map<List<String>, Map<String, String>> byKey(List<Map<String, String>> rows) {
    Map<List<String>, Map<String, String>> byKey = new LinkedHashMap<>();
    rows.forEach(row -> byKey.put(List.of(row.getOrDefault("PartitionKey", ""), row.getOrDefault("RowKey", "")), row));
    return byKey;
  }
}
