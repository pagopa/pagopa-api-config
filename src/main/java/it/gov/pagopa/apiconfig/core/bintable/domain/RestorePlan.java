package it.gov.pagopa.apiconfig.core.bintable.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** What {@code restore} would do to bring the whole table back to a backup. Built by {@link RestorePlanner}. */
public final class RestorePlan {

  private final List<Map<String, String>> toInsert = new ArrayList<>();
  private final List<Map<String, String>> toReplace = new ArrayList<>();
  private final List<Map<String, String>> toDelete = new ArrayList<>();
  private final List<Finding> findings = new ArrayList<>();
  private int unchanged;

  /** In the backup, not in the table. */
  public List<Map<String, String>> toInsert() {
    return Collections.unmodifiableList(toInsert);
  }

  /** In both, with different content: the backup version. */
  public List<Map<String, String>> toReplace() {
    return Collections.unmodifiableList(toReplace);
  }

  /** In the table, not in the backup. */
  public List<Map<String, String>> toDelete() {
    return Collections.unmodifiableList(toDelete);
  }

  public int unchanged() {
    return unchanged;
  }

  public List<Finding> findings() {
    return Collections.unmodifiableList(findings);
  }

  public boolean hasErrors() {
    return findings.stream().anyMatch(Finding::isError);
  }

  public boolean isNoop() {
    return toInsert.isEmpty() && toReplace.isEmpty() && toDelete.isEmpty();
  }

  void addToInsert(Map<String, String> row) {
    toInsert.add(row);
  }

  void addToReplace(Map<String, String> row) {
    toReplace.add(row);
  }

  void addToDelete(Map<String, String> row) {
    toDelete.add(row);
  }

  void countUnchanged() {
    unchanged++;
  }

  void addFinding(Finding finding) {
    findings.add(finding);
  }
}
