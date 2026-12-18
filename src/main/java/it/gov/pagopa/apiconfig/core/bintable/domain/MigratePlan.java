package it.gov.pagopa.apiconfig.core.bintable.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** What {@code migrate} would do. Built by {@link MigratePlanner}; nothing here touches the table. */
public final class MigratePlan {

  /** One row whose ABI changes; {@code row} is the line of the CSV (header = 1). */
  public record Update(
      String bin, String partitionKey, String rowKey, String abiFrom, String abiTo, int row) {}

  /** MIG-W01: the BIN is not in the table. */
  public record NotFound(String bin, String expectedAbi, int row) {}

  /** MIG-W02: a row of the BIN has an ABI other than ABI_FROM, so it is left untouched. */
  public record AbiMismatch(
      String bin, String expectedAbi, String actualAbi, String partitionKey, String rowKey, int row) {}

  /** MIG-W03: the BIN is shared by {@code total} rows, {@code updated} of them are changed. */
  public record MultiRow(String bin, int total, int updated) {}

  public record RowSummary(String partitionKey, String rowKey, String low, String high, String abi) {}

  /**
   * MIG-W04: the BIN is not inside the range of the row being updated, and/or other rows cover it
   * too. Informative: migrate never changes a range.
   */
  public record RangeEvent(
      String bin,
      String paddedBin,
      RowSummary source,
      boolean sourceInRange,
      List<RowSummary> additional) {}

  private final List<Update> updates = new ArrayList<>();
  private final List<NotFound> notFound = new ArrayList<>();
  private final List<AbiMismatch> abiMismatches = new ArrayList<>();
  private final List<MultiRow> multiRow = new ArrayList<>();
  private final List<RangeEvent> rangeEvents = new ArrayList<>();
  private final List<Finding> findings = new ArrayList<>();

  public List<Update> updates() {
    return Collections.unmodifiableList(updates);
  }

  public List<NotFound> notFound() {
    return Collections.unmodifiableList(notFound);
  }

  public List<AbiMismatch> abiMismatches() {
    return Collections.unmodifiableList(abiMismatches);
  }

  public List<MultiRow> multiRow() {
    return Collections.unmodifiableList(multiRow);
  }

  public List<RangeEvent> rangeEvents() {
    return Collections.unmodifiableList(rangeEvents);
  }

  public List<Finding> findings() {
    return Collections.unmodifiableList(findings);
  }

  public boolean hasErrors() {
    return findings.stream().anyMatch(Finding::isError);
  }

  public boolean isNoop() {
    return updates.isEmpty();
  }

  // ---- mutation, reserved to the planner of the same package ------------------------------

  void addUpdate(Update update) {
    updates.add(update);
  }

  void addNotFound(NotFound item) {
    notFound.add(item);
  }

  void addAbiMismatch(AbiMismatch item) {
    abiMismatches.add(item);
  }

  void addMultiRow(MultiRow item) {
    multiRow.add(item);
  }

  void addRangeEvent(RangeEvent item) {
    rangeEvents.add(item);
  }

  void addFinding(Finding finding) {
    findings.add(finding);
  }

  void replaceFindings(List<Finding> sorted) {
    findings.clear();
    findings.addAll(sorted);
  }

  /** The file is atomic: one blocking error and nothing is updated. */
  void rejectFile() {
    updates.clear();
  }
}
