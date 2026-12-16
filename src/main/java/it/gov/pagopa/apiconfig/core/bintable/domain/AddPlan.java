package it.gov.pagopa.apiconfig.core.bintable.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** What {@code add} would do. Built by {@link AddPlanner}; nothing here touches the table. */
public final class AddPlan {

  private final List<Map<String, String>> toInsert = new ArrayList<>();
  private final List<Integer> insertRows = new ArrayList<>(); // spreadsheet line of each insert
  private final List<Map<String, String>> toDelete = new ArrayList<>(); // only with update
  private final List<Finding> findings = new ArrayList<>();
  private final List<String> abisReplaced = new ArrayList<>();
  private final List<Overlap> overlaps = new ArrayList<>();

  public List<Map<String, String>> toInsert() {
    return Collections.unmodifiableList(toInsert);
  }

  public List<Integer> insertRows() {
    return Collections.unmodifiableList(insertRows);
  }

  public List<Map<String, String>> toDelete() {
    return Collections.unmodifiableList(toDelete);
  }

  public List<Finding> findings() {
    return Collections.unmodifiableList(findings);
  }

  public List<String> abisReplaced() {
    return Collections.unmodifiableList(abisReplaced);
  }

  public List<Overlap> overlaps() {
    return Collections.unmodifiableList(overlaps);
  }

  public boolean hasErrors() {
    return findings.stream().anyMatch(Finding::isError);
  }

  public boolean isNoop() {
    return toInsert.isEmpty() && toDelete.isEmpty();
  }

  // ---- mutation, reserved to the planner of the same package ------------------------------

  void addFindings(List<Finding> more) {
    findings.addAll(more);
  }

  void addFinding(Finding finding) {
    findings.add(finding);
  }

  void addOverlap(Overlap overlap) {
    overlaps.add(overlap);
  }

  void addInsert(Map<String, String> entity, int line) {
    toInsert.add(entity);
    insertRows.add(line);
  }

  void setReplacedAbis(List<String> abis, List<Map<String, String>> rowsToDelete) {
    abisReplaced.addAll(abis);
    toDelete.addAll(rowsToDelete);
  }

  /** The file is atomic: one blocking error and nothing is inserted or deleted. */
  void rejectFile() {
    toInsert.clear();
    insertRows.clear();
    toDelete.clear();
    abisReplaced.clear();
  }

  void sortFindings() {
    // Findings without a row first, then by row; the sort is stable so the order of discovery
    // is kept inside the same row (same as the Python plan).
    findings.sort(
        java.util.Comparator.comparing((Finding f) -> f.row() != null)
            .thenComparingInt(f -> f.row() == null ? 0 : f.row()));
  }
}
