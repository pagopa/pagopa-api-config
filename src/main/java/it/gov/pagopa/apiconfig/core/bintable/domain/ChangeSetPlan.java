package it.gov.pagopa.apiconfig.core.bintable.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** What a {@link ChangeSet} would do. Built by {@link ChangeSetPlanner}; nothing here touches the table. */
public final class ChangeSetPlan {

  /**
   * One planned change.
   *
   * @param operation 1-based position in the change set
   * @param before the row as stored ({@code null} for an insert)
   * @param after the row as it will be written, with every schema column ({@code null} for a delete)
   */
  public record Change(int operation, String kind, Map<String, String> before, Map<String, String> after) {}

  private final List<Change> changes = new ArrayList<>();
  private final List<Finding> findings = new ArrayList<>();
  private final List<Overlap> overlaps = new ArrayList<>();

  public List<Change> changes() {
    return Collections.unmodifiableList(changes);
  }

  public List<Finding> findings() {
    return Collections.unmodifiableList(findings);
  }

  public List<Overlap> overlaps() {
    return Collections.unmodifiableList(overlaps);
  }

  public boolean hasErrors() {
    return findings.stream().anyMatch(Finding::isError);
  }

  public boolean isNoop() {
    return changes.isEmpty();
  }

  void addChange(Change change) {
    changes.add(change);
  }

  void addFinding(Finding finding) {
    findings.add(finding);
  }

  void addOverlap(Overlap overlap) {
    overlaps.add(overlap);
  }

  /** The change set is atomic: one blocking error and nothing is planned. */
  void rejectAll() {
    changes.clear();
  }
}
