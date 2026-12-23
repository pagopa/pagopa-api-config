package it.gov.pagopa.apiconfig.core.bintable.domain;

import it.gov.pagopa.apiconfig.core.bintable.domain.Finding.Level;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Decides what {@code add} would do, without touching anything. Port of {@code plan_add} of
 * {@code binmgr/add.py}.
 *
 * <p>The file is atomic: if even one row cannot be inserted the whole file is rejected and nothing
 * is planned, but every blocking problem is still reported so the operator fixes them in one go.
 */
public final class AddPlanner {

  /** Columns the PSP Excel must have. */
  public static final List<String> ADD_COLUMNS =
      List.of("BIN", "ABI", "CIRCUIT", "HIGH_RANGE", "LOW_RANGE", "PRODUCT_CATEGORY");

  /** Values used in the table: P prepaid, C credit, D debit, R revolving. Others are only reported. */
  private static final List<String> PRODUCT_CATEGORIES = List.of("P", "C", "D", "R");

  /** How many RowKeys the warning on the deleted rows without a BIN lists. */
  private static final int MAX_LISTED_ORPHANS = 5;

  private AddPlanner() {}

  /**
   * @param rows rows of the Excel file as read by the reader (line = index + 2)
   * @param current snapshot of the table
   * @param update replace every row of the ABIs present in the file (the {@code --update} mode)
   */
  public static AddPlan plan(
      List<Map<String, String>> rows, List<Map<String, String>> current, boolean update) {
    AddPlan plan = new AddPlan();
    if (!rows.isEmpty()) {
      plan.addFindings(AddValidator.requireColumns(rows.get(0).keySet(), ADD_COLUMNS, "ADD-E02"));
      if (plan.hasErrors()) {
        return plan;
      }
    }

    // --- checks that only need the file ----------------------------------------------------
    plan.addFindings(AddValidator.checkBinColumns(rows));
    plan.addFindings(AddValidator.checkRangeColumns(rows, "LOW_RANGE", "HIGH_RANGE", "BIN"));
    plan.addFindings(AddValidator.checkRangePrecision(rows));
    Set<Integer> brokenLines = new LinkedHashSet<>();
    plan.findings().stream().filter(Finding::isError).forEach(f -> brokenLines.add(f.row()));

    // The working set reproduces the real run: with update the rows of the replaced ABIs are
    // removed BEFORE the checks against the table, and every planned insert joins it so that
    // later rows of the file are checked against earlier ones.
    List<Map<String, String>> working = new ArrayList<>();
    current.forEach(entity -> working.add(new LinkedHashMap<>(entity)));
    if (update) {
      List<String> abis = replacedAbis(rows);
      List<Map<String, String>> deleted = new ArrayList<>();
      List<Map<String, String>> kept = new ArrayList<>();
      for (Map<String, String> entity : working) {
        (abis.contains(AddValidator.text(entity, "ABI")) ? deleted : kept).add(entity);
      }
      plan.setReplacedAbis(abis, deleted);
      warnAboutDeletedRowsWithoutBin(plan, deleted);
      working.clear();
      working.addAll(kept);
    }

    Set<List<String>> existingKeys = new LinkedHashSet<>();
    working.forEach(e -> existingKeys.add(keyOf(e)));
    // Entities planned from the file -> their spreadsheet line (identity, not equality).
    Map<Map<String, String>, Integer> fileLines = new IdentityHashMap<>();

    for (int index = 0; index < rows.size(); index++) {
      Map<String, String> row = rows.get(index);
      String bin = AddValidator.text(row, "BIN");
      int line = index + 2;
      if (bin.isEmpty() || brokenLines.contains(line)) {
        continue; // blank spreadsheet line, or a row that already has its own error
      }
      String padded = RangeMath.padBin(bin);

      // --- checks against the table and the earlier rows of the file -----------------------
      List<Map<String, String>> owners =
          working.stream().filter(e -> RangeMath.rangeContains(e, padded)).toList();
      if (!owners.isEmpty()) {
        plan.addFinding(blockedByOwners(row, bin, padded, line, owners, fileLines));
        plan.addOverlap(overlapOf(row, bin, padded, line, owners, fileLines));
        continue;
      }
      if (existingKeys.contains(List.of(bin, bin))) {
        plan.addFinding(
            new Finding(
                Level.ERROR,
                line,
                "BIN " + bin + ": a row with this key already exists in the table",
                "ADD-E13"));
        continue;
      }

      String category = AddValidator.text(row, "PRODUCT_CATEGORY");
      // Excel cells look like "D - Debito": only the text before the dash is stored.
      category = category.contains("-") ? category.split("-", -1)[0].trim() : category;
      if (!PRODUCT_CATEGORIES.contains(category)) {
        plan.addFinding(
            new Finding(
                Level.WARNING,
                line,
                "BIN " + bin + ": PRODUCT_CATEGORY "
                    + (category.isEmpty() ? "is empty" : "'" + category + "'")
                    + " is not one of " + String.join("/", PRODUCT_CATEGORIES)
                    + " (stored as given)",
                "ADD-W01"));
      }

      Map<String, String> entity = newEntity(row, bin, category);
      // The BIN itself is free, but the whole range may still touch other rows: warn.
      List<Map<String, String>> touched =
          working.stream().filter(e -> RangeMath.rangesOverlap(e, entity)).toList();
      if (!touched.isEmpty()) {
        Set<String> abis = new TreeSet<>();
        touched.forEach(e -> abis.add(e.getOrDefault("ABI", "")));
        plan.addFinding(
            new Finding(
                Level.WARNING,
                line,
                "BIN " + bin + ": the range overlaps existing rows of ABI " + String.join(", ", abis),
                "ADD-W02"));
        plan.addOverlap(overlapOf(row, bin, padded, line, touched, fileLines));
      }
      plan.addInsert(entity, line);
      fileLines.put(entity, line);
      working.add(entity);
      existingKeys.add(List.of(bin, bin));
    }

    if (plan.hasErrors()) {
      plan.rejectFile(); // atomic file: one bad row and nothing is done
    }
    plan.sortFindings();
    return plan;
  }

  /** Rows without a BIN can't be recreated from a file: the operator must see they are going. */
  private static void warnAboutDeletedRowsWithoutBin(
      AddPlan plan, List<Map<String, String>> deleted) {
    List<Map<String, String>> orphans =
        deleted.stream().filter(e -> AddValidator.text(e, "PartitionKey").isEmpty()).toList();
    if (orphans.isEmpty()) {
      return;
    }
    String examples =
        orphans.stream()
            .limit(MAX_LISTED_ORPHANS)
            .map(e -> e.getOrDefault("RowKey", "") + " (ABI " + e.getOrDefault("ABI", "") + ")")
            .collect(Collectors.joining(", "));
    plan.addFinding(
        new Finding(
            Level.WARNING,
            null,
            "--update deletes " + orphans.size() + " row(s) with an empty BIN (PartitionKey). RowKey: "
                + examples
                + (orphans.size() > MAX_LISTED_ORPHANS ? ", ..." : ""),
            "ADD-W03"));
  }

  /** Sorted distinct non-empty ABIs of the file (blank-BIN rows included, as in the CLI). */
  private static List<String> replacedAbis(List<Map<String, String>> rows) {
    Set<String> abis = new TreeSet<>();
    for (Map<String, String> row : rows) {
      String abi = AddValidator.text(row, "ABI");
      if (!abi.isEmpty()) {
        abis.add(abi);
      }
    }
    return new ArrayList<>(abis);
  }

  private static Finding blockedByOwners(
      Map<String, String> row,
      String bin,
      String padded,
      int line,
      List<Map<String, String>> owners,
      Map<Map<String, String>, Integer> fileLines) {
    Set<String> where = new TreeSet<>();
    for (Map<String, String> owner : owners) {
      Integer fileLine = fileLines.get(owner);
      where.add(
          fileLine != null
              ? "row " + fileLine + " of this file"
              : "existing ABI " + owner.getOrDefault("ABI", ""));
    }
    // The PSP overlapping itself is the "replace the PSP" case: point to --update. Not when the
    // overlap is with another ABI or with an earlier row of the same file (update would not help).
    String fileAbi = AddValidator.text(row, "ABI");
    boolean sameAbiOnly =
        owners.stream()
            .allMatch(
                o -> !fileLines.containsKey(o) && AddValidator.text(o, "ABI").equals(fileAbi));
    String hint =
        sameAbiOnly ? ". Same ABI as the file: use --update to replace the rows of this ABI" : "";
    return new Finding(
        Level.ERROR,
        line,
        "BIN " + bin + " (padded " + padded + ") is already inside an existing range ("
            + String.join(", ", where) + ")" + hint,
        "ADD-E12");
  }

  private static Overlap overlapOf(
      Map<String, String> row,
      String bin,
      String padded,
      int line,
      List<Map<String, String>> others,
      Map<Map<String, String>, Integer> fileLines) {
    List<Overlap.Conflict> conflicts = new ArrayList<>();
    for (Map<String, String> other : others) {
      Integer fileLine = fileLines.get(other);
      conflicts.add(
          new Overlap.Conflict(
              fileLine != null ? "file" : "table",
              fileLine,
              other.getOrDefault("PartitionKey", ""),
              other.getOrDefault("RowKey", ""),
              other.getOrDefault("ABI", ""),
              other.getOrDefault("LOW_RANGE", ""),
              other.getOrDefault("HIGH_RANGE", "")));
    }
    return new Overlap(
        line,
        bin,
        padded,
        AddValidator.text(row, "LOW_RANGE"),
        AddValidator.text(row, "HIGH_RANGE"),
        AddValidator.text(row, "ABI"),
        conflicts);
  }

  /** Every schema column is written as a string; PRODUCT_TYPE/CODE are "" when not in the file. */
  private static Map<String, String> newEntity(Map<String, String> row, String bin, String category) {
    Map<String, String> entity = new LinkedHashMap<>();
    entity.put("PartitionKey", bin);
    entity.put("RowKey", bin);
    entity.put("ISSUER_ID", AddValidator.text(row, "ABI"));
    entity.put("ABI", AddValidator.text(row, "ABI"));
    entity.put("CIRCUIT", AddValidator.text(row, "CIRCUIT"));
    entity.put("HIGH_RANGE", AddValidator.text(row, "HIGH_RANGE"));
    entity.put("LOW_RANGE", AddValidator.text(row, "LOW_RANGE"));
    entity.put("PRODUCT_CATEGORY", category);
    entity.put("PRODUCT_TYPE", AddValidator.text(row, "PRODUCT_TYPE"));
    entity.put("PRODUCT_CODE", AddValidator.text(row, "PRODUCT_CODE"));
    return entity;
  }

  /** Identity of a row: PartitionKey alone is NOT unique (a BIN can have many rows). */
  private static List<String> keyOf(Map<String, String> entity) {
    return List.of(entity.getOrDefault("PartitionKey", ""), entity.getOrDefault("RowKey", ""));
  }
}
