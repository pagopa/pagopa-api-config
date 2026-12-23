package it.gov.pagopa.apiconfig.core.bintable.domain;

import it.gov.pagopa.apiconfig.core.bintable.domain.ChangeSet.Operation;
import it.gov.pagopa.apiconfig.core.bintable.domain.ChangeSetPlan.Change;
import it.gov.pagopa.apiconfig.core.bintable.domain.Finding.Level;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Decides what a manual {@link ChangeSet} would do. The operations are simulated IN ORDER on a
 * working copy of the table, so an operation sees the effect of the earlier ones. Like a PSP file,
 * the change set is atomic: one blocking error and nothing is planned, but every error is reported.
 *
 * <p>An insert is judged by {@link AddPlanner} (same rules and ADD- codes as {@code add}). An
 * update is judged only on what it CHANGES: production holds legacy rows with imprecise ranges, and
 * fixing the CIRCUIT of such a row must not be blocked by a range nobody touched.
 */
public final class ChangeSetPlanner {

  private static final List<String> INSERT_COLUMNS =
      List.of("BIN", "ABI", "CIRCUIT", "LOW_RANGE", "HIGH_RANGE", "PRODUCT_CATEGORY", "PRODUCT_TYPE", "PRODUCT_CODE");

  private ChangeSetPlanner() {}

  public static ChangeSetPlan plan(ChangeSet changeSet, List<Map<String, String>> current) {
    ChangeSetPlan plan = new ChangeSetPlan();
    List<Operation> operations = changeSet.operations();
    if (operations == null || operations.isEmpty()) {
      plan.addFinding(error(null, "ROW-E01", "The change set is empty"));
      return plan;
    }

    List<Map<String, String>> working = new ArrayList<>();
    current.forEach(row -> working.add(new LinkedHashMap<>(row)));
    Set<List<String>> touched = new LinkedHashSet<>(); // keys already used by an operation

    for (int index = 0; index < operations.size(); index++) {
      int number = index + 1;
      Operation operation = operations.get(index);
      String malformed = malformation(operation);
      if (malformed != null) {
        plan.addFinding(error(number, "ROW-E01", malformed));
        continue;
      }
      List<String> key = keyOf(operation);
      // Azure refuses two operations on the same row in one batch; one operation says it all.
      if (!touched.add(key)) {
        plan.addFinding(
            error(number, "ROW-E05", "The row " + key.get(0) + "/" + key.get(1) + " is already touched by an earlier operation"));
        continue;
      }
      switch (operation.kind()) {
        case "insert" -> planInsert(plan, working, number, operation);
        case "update" -> planUpdate(plan, working, number, operation);
        default -> planDelete(plan, working, number, operation);
      }
    }
    if (plan.hasErrors()) {
      plan.rejectAll();
    }
    return plan;
  }

  // ---- shape of the operation ---------------------------------------------------------------

  /** Returns what is wrong with the operation itself (ROW-E01), or null. */
  private static String malformation(Operation operation) {
    String kind = operation.kind();
    Map<String, String> values = operation.values() == null ? Map.of() : operation.values();
    if (!List.of("insert", "update", "delete").contains(kind)) {
      return "Unknown operation '" + kind + "': expected insert, update or delete";
    }
    if (kind.equals("insert")) {
      if (AddValidator.text(values, "BIN").isEmpty()) {
        return "An insert needs a BIN";
      }
      return unknownColumn(values, INSERT_COLUMNS);
    }
    if (blank(operation.partitionKey()) || blank(operation.rowKey())) {
      return "An " + kind + " needs the PartitionKey and the RowKey of the row";
    }
    if (kind.equals("update")) {
      if (values.isEmpty()) {
        return "An update needs at least one value to change";
      }
      List<String> allowed = new ArrayList<>(RangeMath.SCHEMA_COLUMNS);
      allowed.addAll(RangeMath.KEY_COLUMNS);
      return unknownColumn(values, allowed);
    }
    return null;
  }

  private static String unknownColumn(Map<String, String> values, List<String> allowed) {
    for (String column : values.keySet()) {
      if (!allowed.contains(column)) {
        return "Column '" + column + "' is not part of the BIN table";
      }
    }
    return null;
  }

  private static boolean blank(String value) {
    return value == null || value.isBlank();
  }

  private static List<String> keyOf(Operation operation) {
    if (operation.kind().equals("insert")) {
      String bin = AddValidator.text(operation.values(), "BIN");
      return List.of(bin, bin); // add stores PartitionKey = RowKey = BIN
    }
    return List.of(operation.partitionKey(), operation.rowKey());
  }

  // ---- insert -------------------------------------------------------------------------------

  private static void planInsert(ChangeSetPlan plan, List<Map<String, String>> working, int number, Operation operation) {
    Map<String, String> row = new LinkedHashMap<>();
    INSERT_COLUMNS.forEach(column -> row.put(column, AddValidator.text(operation.values(), column)));

    AddPlan added = AddPlanner.plan(List.of(row), working, false);
    // AddPlanner talks about spreadsheet lines (the only row is line 2): here it is the operation.
    for (Finding finding : added.findings()) {
      plan.addFinding(new Finding(finding.level(), finding.row() == null ? null : number, finding.message(), finding.code()));
    }
    for (Overlap overlap : added.overlaps()) {
      plan.addOverlap(
          new Overlap(number, overlap.bin(), overlap.paddedBin(), overlap.low(), overlap.high(), overlap.abi(), overlap.conflicts()));
    }
    if (!added.hasErrors() && !added.toInsert().isEmpty()) {
      Map<String, String> entity = added.toInsert().get(0);
      plan.addChange(new Change(number, "insert", null, entity));
      working.add(entity);
    }
  }

  // ---- update -------------------------------------------------------------------------------

  private static void planUpdate(ChangeSetPlan plan, List<Map<String, String>> working, int number, Operation operation) {
    Map<String, String> before = find(working, operation);
    if (before == null) {
      plan.addFinding(missing(number, operation));
      return;
    }
    Map<String, String> after = normalized(before);
    Set<String> changed = new LinkedHashSet<>();
    for (Map.Entry<String, String> value : operation.values().entrySet()) {
      String column = value.getKey();
      String newValue = value.getValue() == null ? "" : value.getValue();
      if (RangeMath.KEY_COLUMNS.contains(column)) {
        if (!newValue.equals(before.get(column))) {
          plan.addFinding(error(number, "ROW-E03", "The key cannot change: " + column + " " + before.get(column) + " -> " + newValue
              + ". Delete the row and insert a new one"));
          return;
        }
        continue;
      }
      if (!newValue.equals(after.get(column))) {
        changed.add(column);
      }
      after.put(column, newValue);
    }

    boolean rangeTouched = changed.contains("LOW_RANGE") || changed.contains("HIGH_RANGE");
    if (rangeTouched) {
      String problem = rangeProblem(after.get("LOW_RANGE"), after.get("HIGH_RANGE"));
      if (problem != null) {
        plan.addFinding(error(number, "ROW-E04", problem));
        return;
      }
      String imprecise = impreciseRange(after, changed);
      if (imprecise != null) {
        plan.addFinding(warning(number, "ROW-W01", imprecise));
      }
    }
    if (rangeTouched || changed.contains("ABI")) {
      warnOverlap(plan, working, number, before, after);
    }

    plan.addChange(new Change(number, "update", before, after));
    replace(working, before, after);
  }

  /** ROW-E04: what the table (and afm-calculator) cannot take, judged on the final values. */
  private static String rangeProblem(String low, String high) {
    Optional<BigInteger> lowNumber = RangeMath.toNumber(low);
    Optional<BigInteger> highNumber = RangeMath.toNumber(high);
    if (lowNumber.isEmpty() || highNumber.isEmpty()) {
      return "LOW_RANGE and HIGH_RANGE must be made of digits only and not empty";
    }
    if (lowNumber.get().compareTo(RangeMath.LONG_MAX) > 0 || highNumber.get().compareTo(RangeMath.LONG_MAX) > 0) {
      return "LOW_RANGE and HIGH_RANGE cannot be above Java Long.MAX_VALUE (" + RangeMath.LONG_MAX + ")";
    }
    if (lowNumber.get().compareTo(highNumber.get()) > 0) {
      return "LOW_RANGE is greater than HIGH_RANGE";
    }
    return null;
  }

  /** ROW-W01, only for the columns this update changed (legacy values are left alone). */
  private static String impreciseRange(Map<String, String> after, Set<String> changed) {
    List<String> notes = new ArrayList<>();
    for (String column : List.of("LOW_RANGE", "HIGH_RANGE")) {
      if (changed.contains(column) && after.get(column).length() != RangeMath.RANGE_LENGTH) {
        notes.add(column + " is " + after.get(column).length() + " characters long (19 expected)");
      }
    }
    String bin = after.get("PartitionKey");
    if (AddValidator.isDigits(bin)) {
      List<String> precise =
          RangeMath.columnsMorePreciseThanBin(bin, RangeMath.padLow(after.get("LOW_RANGE")), RangeMath.padHigh(after.get("HIGH_RANGE")));
      for (String column : precise) {
        if (changed.contains(column)) {
          notes.add(column + " is more precise than the BIN " + bin + ": AFM can never match it");
        }
      }
    }
    return notes.isEmpty() ? null : String.join("; ", notes);
  }

  /** ROW-W02: the new range collides with rows of other ABIs (a warning, as for add). */
  private static void warnOverlap(
      ChangeSetPlan plan, List<Map<String, String>> working, int number, Map<String, String> before, Map<String, String> after) {
    List<Map<String, String>> others =
        working.stream()
            .filter(other -> !Rows.sameKey(other, before))
            .filter(other -> !other.getOrDefault("ABI", "").equals(after.get("ABI")))
            .filter(other -> RangeMath.rangesOverlap(other, after))
            .toList();
    if (others.isEmpty()) {
      return;
    }
    Set<String> abis = new TreeSet<>();
    others.forEach(other -> abis.add(other.getOrDefault("ABI", "")));
    String bin = after.get("PartitionKey");
    plan.addFinding(warning(number, "ROW-W02", "BIN " + bin + ": the range overlaps rows of ABI " + String.join(", ", abis)));
    List<Overlap.Conflict> conflicts = new ArrayList<>();
    for (Map<String, String> other : others) {
      conflicts.add(
          new Overlap.Conflict(
              "table", null, other.getOrDefault("PartitionKey", ""), other.getOrDefault("RowKey", ""),
              other.getOrDefault("ABI", ""), other.getOrDefault("LOW_RANGE", ""), other.getOrDefault("HIGH_RANGE", "")));
    }
    plan.addOverlap(
        new Overlap(number, bin, RangeMath.padBin(bin), after.get("LOW_RANGE"), after.get("HIGH_RANGE"), after.get("ABI"), conflicts));
  }

  // ---- delete -------------------------------------------------------------------------------

  private static void planDelete(ChangeSetPlan plan, List<Map<String, String>> working, int number, Operation operation) {
    Map<String, String> before = find(working, operation);
    if (before == null) {
      plan.addFinding(missing(number, operation));
      return;
    }
    working.remove(before);
    String bin = before.getOrDefault("PartitionKey", "");
    // ROW-W03: after the delete no row answers for the BIN any more (afm-calculator finds nothing).
    if (AddValidator.isDigits(bin)) {
      String padded = RangeMath.padBin(bin);
      if (working.stream().noneMatch(row -> RangeMath.rangeContains(row, padded))) {
        plan.addFinding(warning(number, "ROW-W03", "BIN " + bin + " will not be covered by any row after this delete"));
      }
    }
    plan.addChange(new Change(number, "delete", before, null));
  }

  // ---- helpers ------------------------------------------------------------------------------

  private static Map<String, String> find(List<Map<String, String>> working, Operation operation) {
    return working.stream()
        .filter(row -> operation.partitionKey().equals(row.get("PartitionKey")) && operation.rowKey().equals(row.get("RowKey")))
        .findFirst()
        .orElse(null);
  }

  private static void replace(List<Map<String, String>> working, Map<String, String> before, Map<String, String> after) {
    working.set(working.indexOf(before), after);
  }

  /** The row with every schema column present ({@code ""} when the stored row lacks it). */
  private static Map<String, String> normalized(Map<String, String> row) {
    Map<String, String> copy = new LinkedHashMap<>(row);
    RangeMath.SCHEMA_COLUMNS.forEach(column -> copy.putIfAbsent(column, ""));
    copy.replaceAll((column, value) -> value == null ? "" : value);
    return copy;
  }

  private static Finding missing(int number, Operation operation) {
    return error(number, "ROW-E02", "No row with key " + operation.partitionKey() + "/" + operation.rowKey() + " in the table");
  }

  private static Finding error(Integer row, String code, String message) {
    return new Finding(Level.ERROR, row, message, code);
  }

  private static Finding warning(Integer row, String code, String message) {
    return new Finding(Level.WARNING, row, message, code);
  }
}
