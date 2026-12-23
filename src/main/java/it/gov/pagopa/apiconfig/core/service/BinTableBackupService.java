package it.gov.pagopa.apiconfig.core.service;

import it.gov.pagopa.apiconfig.core.bintable.domain.BackupFormat;
import it.gov.pagopa.apiconfig.core.bintable.domain.BackupInfo;
import it.gov.pagopa.apiconfig.core.bintable.domain.BackupOperation;
import it.gov.pagopa.apiconfig.core.bintable.domain.CheckFailedException;
import it.gov.pagopa.apiconfig.core.bintable.domain.Finding;
import it.gov.pagopa.apiconfig.core.bintable.domain.SnapshotFingerprint;
import it.gov.pagopa.apiconfig.core.bintable.infra.BinTableEnvironment;
import it.gov.pagopa.apiconfig.core.bintable.infra.BinTableProperties;
import it.gov.pagopa.apiconfig.core.bintable.port.BackupStore;
import it.gov.pagopa.apiconfig.core.bintable.port.BinTableStore;
import it.gov.pagopa.apiconfig.core.exception.AppError;
import it.gov.pagopa.apiconfig.core.exception.AppException;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Creates, lists and reads the backups of the BIN table. A backup is the CSV of the whole table,
 * stored in the backup container before any write: if it cannot be stored, nothing is written.
 */
@Slf4j
@Service
public class BinTableBackupService {

  /** Longest label accepted (blob metadata is limited to 8KB in all). */
  public static final int MAX_LABEL_LENGTH = 200;

  private static final String CREATED_BY = "api-config";
  private static final String TOOL_VERSION = "api-config";

  private final BinTableProperties properties;
  private final BinTableStore table;
  private final BackupStore backups;
  private final Clock clock;

  @Autowired
  public BinTableBackupService(BinTableProperties properties, BinTableStore table, BackupStore backups) {
    this(properties, table, backups, Clock.systemUTC());
  }

  BinTableBackupService(BinTableProperties properties, BinTableStore table, BackupStore backups, Clock clock) {
    this.properties = properties;
    this.table = table;
    this.backups = backups;
    this.clock = clock;
  }

  /** A backup downloaded and checked: its rows and the non blocking findings (RST-W02). */
  public record Downloaded(BackupInfo info, List<Map<String, String>> rows, List<Finding> findings) {}

  /** Backup of the table as it is now. */
  public BackupInfo create(BackupOperation operation, String label, String sourceFile) {
    return createFrom(table.readSnapshot(), operation, label, sourceFile);
  }

  /**
   * Backup of rows the caller has already read (and fingerprint-checked): the backup is exactly the
   * state the plan was made on.
   *
   * @param sourceFile name of the uploaded file, only for add / add-update / migrate; "" otherwise
   */
  public BackupInfo createFrom(
      List<Map<String, String>> rows, BackupOperation operation, String label, String sourceFile) {
    if (label != null && label.length() > MAX_LABEL_LENGTH) {
      throw new AppException(
          AppError.BIN_TABLE_BAD_REQUEST, "The label is longer than " + MAX_LABEL_LENGTH + " characters");
    }
    BinTableEnvironment environment = environment();
    Instant now = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
    String name = BackupFormat.blobName(environment.tableName(), now, operation);
    String cleanFile = BackupFormat.sanitizeSourceFile(sourceFile);
    try {
      byte[] csv = SnapshotFingerprint.serializeRows(rows);
      Map<String, String> metadata =
          BackupFormat.metadata(
              operation,
              rows.size(),
              SnapshotFingerprint.sha256(csv),
              CREATED_BY,
              TOOL_VERSION,
              environment.tableName(),
              now,
              label,
              cleanFile);
      backups.upload(name, csv, metadata);
      log.info("BIN table backup stored: {}", name);
      return BackupFormat.info(name, metadata);
    } catch (AppException e) {
      throw e;
    } catch (Exception e) {
      // Only the type: never the message, it may carry endpoint details.
      log.error("BIN table backup failed: {}", e.getClass().getSimpleName());
      throw new AppException(AppError.BIN_TABLE_BACKUP_FAILED);
    }
  }

  /** Backups of this table in ascending time order; {@code from}/{@code to} are inclusive and optional. */
  public List<BackupInfo> list(Instant from, Instant to) {
    return backups.list(environment().tableName() + "/").stream()
        .filter(info -> info.createdUtc() != null)
        .filter(info -> from == null || !info.createdUtc().isBefore(from))
        .filter(info -> to == null || !info.createdUtc().isAfter(to))
        .sorted(Comparator.comparing(BackupInfo::createdUtc))
        .toList();
  }

  /**
   * Downloads and verifies a backup. {@code name} is the blob name or just the part after the
   * table ({@code yyyyMMddTHHmmssZ_operation.csv}). Checks, as the CLI: RST-E01 not found, RST-E02
   * sha256 or row count differ from the ones stored at creation, RST-E03 malformed; RST-W02 (a
   * warning) when the blob has no integrity metadata.
   */
  public Downloaded download(String name) {
    String tableName = environment().tableName();
    String blobName = name.contains("/") ? name : tableName + "/" + name;
    BackupInfo info =
        backups.list(tableName + "/").stream()
            .filter(candidate -> candidate.blobName().equals(blobName))
            .findFirst()
            .orElseThrow(() -> new AppException(AppError.BIN_TABLE_BACKUP_NOT_FOUND, name));

    byte[] csv;
    try {
      csv = backups.download(blobName);
    } catch (NoSuchElementException e) {
      throw new AppException(AppError.BIN_TABLE_BACKUP_NOT_FOUND, name);
    }

    if (info.sha256() != null && !info.sha256().equals(SnapshotFingerprint.sha256(csv))) {
      throw invalid("RST-E02", "sha256 mismatch: the file was modified or corrupted");
    }
    List<Map<String, String>> rows;
    try {
      rows = BackupFormat.parseRows(csv);
    } catch (CheckFailedException e) {
      throw invalid(e.getCode(), e.getMessage());
    }
    if (info.rowCount() != null && info.rowCount() != rows.size()) {
      throw invalid(
          "RST-E02", "row count mismatch: the file has " + rows.size() + " rows, the metadata says " + info.rowCount());
    }
    List<Finding> findings = List.of();
    if (info.sha256() == null || info.rowCount() == null) {
      findings =
          List.of(
              new Finding(
                  Finding.Level.WARNING,
                  null,
                  "The backup has no integrity metadata (sha256/row_count): the check was skipped",
                  "RST-W02"));
    }
    return new Downloaded(info, rows, findings);
  }

  /**
   * Deletes a backup of this table. {@code name} is the blob name or just the part after the table;
   * only a blob listed under this table can be deleted, whatever the name looks like.
   *
   * @throws AppException BIN_TABLE_BACKUP_NOT_FOUND if there is no such backup
   */
  public void delete(String name) {
    String tableName = environment().tableName();
    String requested = name.contains("/") ? name : tableName + "/" + name;
    // From here on only the name of the stored backup is used (never the text sent by the caller), so
    // nothing the caller typed ends up in the log or in the delete call.
    String blobName =
        backups.list(tableName + "/").stream()
            .map(BackupInfo::blobName)
            .filter(requested::equals)
            .findFirst()
            .orElseThrow(() -> new AppException(AppError.BIN_TABLE_BACKUP_NOT_FOUND, name));
    try {
      backups.delete(blobName);
    } catch (NoSuchElementException e) {
      throw new AppException(AppError.BIN_TABLE_BACKUP_NOT_FOUND, name);
    }
    log.info("BIN table backup deleted: {}", blobName);
  }

  private BinTableEnvironment environment() {
    return properties.environment().orElseThrow(() -> new AppException(AppError.BIN_TABLE_NOT_CONFIGURED));
  }

  private static AppException invalid(String code, String message) {
    return new AppException(AppError.BIN_TABLE_BACKUP_INVALID, "[" + code + "] " + message);
  }
}
