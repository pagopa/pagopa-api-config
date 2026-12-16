package it.gov.pagopa.apiconfig.core.bintable.domain;

import java.util.Arrays;
import java.util.Optional;

/**
 * The operation a backup was taken for. The id is part of the blob name and of the metadata, so the
 * CLI and this application read each other's backups.
 */
public enum BackupOperation {
  ADD("add"),
  ADD_UPDATE("add-update"),
  MIGRATE("migrate"),
  MANUAL("manual"),
  PRE_RESTORE("pre-restore"),
  /** Manual change of single rows (insert / update / delete). */
  ROW_EDIT("row-edit");

  private final String id;

  BackupOperation(String id) {
    this.id = id;
  }

  public String id() {
    return id;
  }

  public static Optional<BackupOperation> fromId(String id) {
    return Arrays.stream(values()).filter(op -> op.id.equals(id)).findFirst();
  }
}
