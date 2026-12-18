package it.gov.pagopa.apiconfig.core.service;

import it.gov.pagopa.apiconfig.core.bintable.domain.AddPlan;
import it.gov.pagopa.apiconfig.core.bintable.domain.AddPlanner;
import it.gov.pagopa.apiconfig.core.bintable.domain.BackupInfo;
import it.gov.pagopa.apiconfig.core.bintable.domain.BackupOperation;
import it.gov.pagopa.apiconfig.core.bintable.csv.MigrationCsvReader;
import it.gov.pagopa.apiconfig.core.bintable.domain.ChangeSet;
import it.gov.pagopa.apiconfig.core.bintable.domain.ChangeSetPlan;
import it.gov.pagopa.apiconfig.core.bintable.domain.ChangeSetPlanner;
import it.gov.pagopa.apiconfig.core.bintable.domain.CheckFailedException;
import it.gov.pagopa.apiconfig.core.bintable.domain.Finding;
import it.gov.pagopa.apiconfig.core.bintable.domain.MigratePlan;
import it.gov.pagopa.apiconfig.core.bintable.domain.MigratePlanner;
import it.gov.pagopa.apiconfig.core.bintable.domain.RestorePlan;
import it.gov.pagopa.apiconfig.core.bintable.domain.RestorePlanner;
import it.gov.pagopa.apiconfig.core.bintable.domain.Rows;
import it.gov.pagopa.apiconfig.core.bintable.domain.SnapshotFingerprint;
import it.gov.pagopa.apiconfig.core.bintable.excel.ExcelReader;
import it.gov.pagopa.apiconfig.core.bintable.port.BinTableStore;
import it.gov.pagopa.apiconfig.core.bintable.port.StoredRow;
import it.gov.pagopa.apiconfig.core.bintable.port.TableOperation;
import it.gov.pagopa.apiconfig.core.exception.AppError;
import it.gov.pagopa.apiconfig.core.exception.AppException;
import it.gov.pagopa.apiconfig.core.model.PageInfo;
import it.gov.pagopa.apiconfig.core.model.bintable.ApplyResult;
import it.gov.pagopa.apiconfig.core.model.bintable.BackupDto;
import it.gov.pagopa.apiconfig.core.model.bintable.BinTableInfo;
import it.gov.pagopa.apiconfig.core.model.bintable.ChangeSetAnalysis;
import it.gov.pagopa.apiconfig.core.model.bintable.FindingDto;
import it.gov.pagopa.apiconfig.core.model.bintable.MigrateAnalysis;
import it.gov.pagopa.apiconfig.core.model.bintable.RestoreAnalysis;
import it.gov.pagopa.apiconfig.core.model.bintable.BackupList;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.IntStream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * The write use cases of the BIN table. Each one only decides WHAT to write (a pure plan turned
 * into table operations); {@link ApplyRunner} does the safe part: fingerprint check, backup, writes
 * and final verification.
 */
@Slf4j
@Service
public class BinTableWriteService {

  private final BinTableService readService;
  private final BinTableStore table;
  private final ApplyRunner runner;
  private final BinTableBackupService backupService;

  public BinTableWriteService(
      BinTableService readService, BinTableStore table, ApplyRunner runner, BinTableBackupService backupService) {
    this.readService = readService;
    this.table = table;
    this.runner = runner;
    this.backupService = backupService;
  }

  // ---- add ----------------------------------------------------------------------------------

  /**
   * Applies the PSP Excel: the backup ({@code add}, or {@code add-update}) is stored first, then the
   * rows of the replaced ABIs are deleted (update mode) and the new rows inserted. A failed delete
   * stops before any insert.
   */
  public ApplyResult applyAdd(MultipartFile file, boolean update, String fingerprint, String label) {
    List<Map<String, String>> fileRows = readExcel(file);
    AddPlan[] planned = new AddPlan[1]; // the plan the runner computed, needed to verify the result

    return runner.run(
        fingerprint,
        update ? BackupOperation.ADD_UPDATE : BackupOperation.ADD,
        label,
        file.getOriginalFilename(),
        stored -> {
          AddPlan plan = AddPlanner.plan(fileRows, valuesOf(stored), update);
          planned[0] = plan;
          List<TableOperation> deletes = new ArrayList<>();
          for (Map<String, String> row : plan.toDelete()) {
            deletes.add(
                new TableOperation.Delete(row.get("PartitionKey"), row.get("RowKey"), etagOf(stored, row)));
          }
          List<TableOperation> inserts = new ArrayList<>();
          plan.toInsert().forEach(entity -> inserts.add(new TableOperation.Insert(entity)));
          return new ApplyRunner.WritePlan(deletes, inserts, true, plan.findings(), plan.hasErrors());
        },
        after -> {
          AddPlan plan = planned[0];
          return plan.toInsert().stream().allMatch(entity -> containsRow(after, entity))
              && plan.toDelete().stream().noneMatch(row -> hasKey(after, row));
        });
  }

  private List<Map<String, String>> readExcel(MultipartFile file) {
    try (InputStream in = file.getInputStream()) {
      return ExcelReader.read(in);
    } catch (CheckFailedException e) {
      throw new AppException(AppError.BIN_TABLE_PLAN_REJECTED, e.getCode() + " " + e.getMessage());
    } catch (IOException e) {
      throw new AppException(AppError.BIN_TABLE_PLAN_REJECTED, "ADD-E01 The file cannot be read");
    }
  }

  // ---- migrate ------------------------------------------------------------------------------

  /**
   * Dry-run of {@code migrate}: reads the CSV and plans against the current table. Nothing is
   * written. A CSV that cannot be read is reported as a rejected analysis (MIG-E01, MIG-E02), like
   * an unreadable Excel in the add analysis.
   */
  public MigrateAnalysis analyzeMigrate(MultipartFile file) {
    BinTableInfo info = readService.info();
    List<Map<String, String>> csvRows;
    try (InputStream in = file.getInputStream()) {
      csvRows = MigrationCsvReader.read(in);
    } catch (CheckFailedException e) {
      return rejectedMigration(info, new Finding(Finding.Level.ERROR, null, e.getMessage(), e.getCode()));
    } catch (IOException e) {
      return rejectedMigration(info, new Finding(Finding.Level.ERROR, null, "The file cannot be read", "MIG-E01"));
    }

    List<Map<String, String>> current = table.readSnapshot();
    MigratePlan plan = MigratePlanner.plan(csvRows, current);
    log.info(
        "BIN table migrate analysis: {} rows, {} errors, {} updates",
        csvRows.size(),
        plan.findings().stream().filter(Finding::isError).count(),
        plan.updates().size());

    List<FindingDto> errors = new ArrayList<>();
    List<FindingDto> warnings = new ArrayList<>();
    Map<String, Integer> summary = new TreeMap<>();
    for (Finding finding : plan.findings()) {
      (finding.isError() ? errors : warnings).add(toDto(finding));
      summary.merge(finding.code(), 1, Integer::sum);
    }
    // MIG-W01, W02 and W04 are sections of the plan, not messages: count them from the sections.
    if (!plan.notFound().isEmpty()) {
      summary.put("MIG-W01", plan.notFound().size());
    }
    if (!plan.abiMismatches().isEmpty()) {
      summary.put("MIG-W02", plan.abiMismatches().size());
    }
    if (!plan.rangeEvents().isEmpty()) {
      summary.put("MIG-W04", plan.rangeEvents().size());
    }
    return MigrateAnalysis.builder()
        .info(info)
        .fingerprint(SnapshotFingerprint.fingerprint(current))
        .accepted(!plan.hasErrors())
        .updates(plan.updates().stream().map(MigrateAnalysis.MigrateUpdate::of).toList())
        .notFound(plan.notFound().stream().map(MigrateAnalysis.MigrateNotFound::of).toList())
        .abiMismatches(plan.abiMismatches().stream().map(MigrateAnalysis.MigrateAbiMismatch::of).toList())
        .multiRow(plan.multiRow().stream().map(MigrateAnalysis.MigrateMultiRow::of).toList())
        .rangeEvents(plan.rangeEvents().stream().map(MigrateAnalysis.MigrateRangeEvent::of).toList())
        .errors(errors)
        .warnings(warnings)
        .summaryByCode(summary)
        .build();
  }

  /**
   * Applies the migrate CSV: backup ({@code migrate}, with the name of the CSV) first, then one
   * MERGE per row that changes only its {@code ABI}. A row moved twice in the same file is written
   * once, with its final ABI (Azure does not accept two operations on one row in a batch).
   */
  public ApplyResult applyMigrate(MultipartFile file, String fingerprint, String label) {
    List<Map<String, String>> csvRows = readCsv(file);
    Map<List<String>, String> expectedAbi = new LinkedHashMap<>(); // the plan's final ABI per row

    return runner.run(
        fingerprint,
        BackupOperation.MIGRATE,
        label,
        file.getOriginalFilename(),
        stored -> {
          MigratePlan plan = MigratePlanner.plan(csvRows, valuesOf(stored));
          expectedAbi.clear();
          plan.updates().forEach(u -> expectedAbi.put(List.of(u.partitionKey(), u.rowKey()), u.abiTo()));
          List<TableOperation> merges = new ArrayList<>();
          for (Map.Entry<List<String>, String> entry : expectedAbi.entrySet()) {
            String etag =
                etagOf(stored, Map.of("PartitionKey", entry.getKey().get(0), "RowKey", entry.getKey().get(1)));
            merges.add(
                new TableOperation.Merge(
                    entry.getKey().get(0), entry.getKey().get(1), Map.of("ABI", entry.getValue()), etag));
          }
          return new ApplyRunner.WritePlan(List.of(), merges, false, plan.findings(), plan.hasErrors());
        },
        after ->
            expectedAbi.entrySet().stream()
                .allMatch(
                    entry ->
                        after.stream()
                            .anyMatch(
                                row ->
                                    row.get("PartitionKey").equals(entry.getKey().get(0))
                                        && row.get("RowKey").equals(entry.getKey().get(1))
                                        && entry.getValue().equals(row.get("ABI")))));
  }

  private List<Map<String, String>> readCsv(MultipartFile file) {
    try (InputStream in = file.getInputStream()) {
      return MigrationCsvReader.read(in);
    } catch (CheckFailedException e) {
      throw new AppException(AppError.BIN_TABLE_PLAN_REJECTED, e.getCode() + " " + e.getMessage());
    } catch (IOException e) {
      throw new AppException(AppError.BIN_TABLE_PLAN_REJECTED, "MIG-E01 The file cannot be read");
    }
  }

  private static MigrateAnalysis rejectedMigration(BinTableInfo info, Finding error) {
    return MigrateAnalysis.builder()
        .info(info)
        .accepted(false)
        .updates(List.of())
        .notFound(List.of())
        .abiMismatches(List.of())
        .multiRow(List.of())
        .rangeEvents(List.of())
        .errors(List.of(toDto(error)))
        .warnings(List.of())
        .summaryByCode(Map.of(error.code(), 1))
        .build();
  }

  private static FindingDto toDto(Finding finding) {
    return FindingDto.builder().code(finding.code()).row(finding.row()).message(finding.message()).build();
  }

  // ---- restore ------------------------------------------------------------------------------

  /** Dry-run of a restore: integrity check of the backup (RST-E01..E03) and the diff with the table. */
  public RestoreAnalysis analyzeRestore(String backupName) {
    BinTableInfo info = readService.info();
    BinTableBackupService.Downloaded backup = backupService.download(backupName);
    List<Map<String, String>> current = table.readSnapshot();
    RestorePlan plan = RestorePlanner.plan(current, backup.rows());

    List<FindingDto> errors = new ArrayList<>();
    List<FindingDto> warnings = new ArrayList<>();
    for (Finding finding : concat(backup.findings(), plan.findings())) {
      (finding.isError() ? errors : warnings).add(toDto(finding));
    }
    log.info(
        "BIN table restore analysis: {} to insert, {} to replace, {} to delete, {} unchanged",
        plan.toInsert().size(),
        plan.toReplace().size(),
        plan.toDelete().size(),
        plan.unchanged());
    return RestoreAnalysis.builder()
        .info(info)
        .fingerprint(SnapshotFingerprint.fingerprint(current))
        .backup(BackupDto.of(backup.info()))
        .accepted(!plan.hasErrors())
        .toInsert(plan.toInsert())
        .toReplace(plan.toReplace())
        .toDelete(plan.toDelete())
        .unchanged(plan.unchanged())
        .errors(errors)
        .warnings(warnings)
        .note(RestoreAnalysis.NOTE)
        .build();
  }

  /**
   * Brings the whole table back to the backup. A {@code pre-restore} backup of the current state is
   * stored first, so even a restore of the wrong backup can be undone. Rows are upserted first and
   * deleted last, so the table is never empty; if an upsert fails the deletes are skipped. The
   * result is verified against the backup. Running it again after an interruption is safe.
   */
  public ApplyResult applyRestore(String backupName, String fingerprint, String label) {
    BinTableBackupService.Downloaded backup = backupService.download(backupName);

    return runner.run(
        fingerprint,
        BackupOperation.PRE_RESTORE,
        label,
        "",
        stored -> {
          RestorePlan plan = RestorePlanner.plan(valuesOf(stored), backup.rows());
          List<TableOperation> upserts = new ArrayList<>();
          plan.toInsert().forEach(row -> upserts.add(new TableOperation.Upsert(row)));
          plan.toReplace().forEach(row -> upserts.add(new TableOperation.Upsert(row)));
          List<TableOperation> deletes = new ArrayList<>();
          for (Map<String, String> row : plan.toDelete()) {
            deletes.add(new TableOperation.Delete(row.get("PartitionKey"), row.get("RowKey"), etagOf(stored, row)));
          }
          List<Finding> findings = new ArrayList<>(backup.findings());
          findings.addAll(plan.findings());
          return new ApplyRunner.WritePlan(upserts, deletes, true, findings, plan.hasErrors());
        },
        after -> RestorePlanner.plan(after, backup.rows()).isNoop());
  }

  private static List<Finding> concat(List<Finding> a, List<Finding> b) {
    List<Finding> all = new ArrayList<>(a);
    all.addAll(b);
    return all;
  }

  // ---- manual changes -----------------------------------------------------------------------

  /** Dry-run of a set of manual row changes (insert, update, delete). Nothing is written. */
  public ChangeSetAnalysis analyzeChanges(ChangeSet changeSet) {
    BinTableInfo info = readService.info();
    List<Map<String, String>> current = table.readSnapshot();
    ChangeSetPlan plan = ChangeSetPlanner.plan(changeSet, current);

    List<FindingDto> errors = new ArrayList<>();
    List<FindingDto> warnings = new ArrayList<>();
    Map<String, Integer> summary = new TreeMap<>();
    for (Finding finding : plan.findings()) {
      (finding.isError() ? errors : warnings).add(toDto(finding));
      summary.merge(finding.code(), 1, Integer::sum);
    }
    log.info(
        "BIN table change set analysis: {} operations, {} errors, {} changes",
        changeSet.operations().size(),
        errors.size(),
        plan.changes().size());
    return ChangeSetAnalysis.builder()
        .info(info)
        .fingerprint(SnapshotFingerprint.fingerprint(current))
        .accepted(!plan.hasErrors())
        .changes(plan.changes().stream().map(ChangeSetAnalysis.ChangeDto::of).toList())
        .overlaps(plan.overlaps().stream().map(BinTableService::toDto).toList())
        .errors(errors)
        .warnings(warnings)
        .summaryByCode(summary)
        .build();
  }

  /**
   * Applies a set of manual changes: backup ({@code row-edit}) first, then the deletes, inserts and
   * replaces. An update replaces the row only if nobody changed it since it was read (ETag). Each
   * row is touched by one operation only (ROW-E05), so the order of the writes does not matter.
   */
  public ApplyResult applyChanges(ChangeSet changeSet, String fingerprint, String label) {
    ChangeSetPlan[] planned = new ChangeSetPlan[1]; // needed to verify the result

    return runner.run(
        fingerprint,
        BackupOperation.ROW_EDIT,
        label,
        "",
        stored -> {
          ChangeSetPlan plan = ChangeSetPlanner.plan(changeSet, valuesOf(stored));
          planned[0] = plan;
          List<TableOperation> deletes = new ArrayList<>();
          List<TableOperation> writes = new ArrayList<>();
          for (ChangeSetPlan.Change change : plan.changes()) {
            switch (change.kind()) {
              case "insert" -> writes.add(new TableOperation.Insert(change.after()));
              case "update" -> writes.add(new TableOperation.Replace(change.after(), etagOf(stored, change.before())));
              default ->
                  deletes.add(
                      new TableOperation.Delete(
                          change.before().get("PartitionKey"), change.before().get("RowKey"), etagOf(stored, change.before())));
            }
          }
          return new ApplyRunner.WritePlan(deletes, writes, false, plan.findings(), plan.hasErrors());
        },
        after ->
            planned[0].changes().stream()
                .allMatch(
                    change ->
                        change.after() == null
                            ? !hasKey(after, change.before())
                            : containsRow(after, change.after())));
  }

  // ---- backups ------------------------------------------------------------------------------

  /** A backup taken now, on request: not tied to any change, so it has no source file. */
  public BackupDto createManualBackup(String label) {
    return BackupDto.of(backupService.create(BackupOperation.MANUAL, label, ""));
  }

  /**
   * One page of the backups, newest first. {@code from} and {@code to} are ISO-8601 (a date, or a
   * date-time with or without offset; no offset means UTC); a {@code to} given as a date includes
   * that whole day. The period is applied before the page is cut.
   */
  public BackupList listBackups(String from, String to, int page, int limit) {
    // the service answers oldest first: the newest backup is the one a user usually looks for
    List<BackupInfo> oldestFirst = backupService.list(parseWhen(from, false), parseWhen(to, true));
    List<BackupDto> all = IntStream.range(0, oldestFirst.size())
        .mapToObj(index -> BackupDto.of(oldestFirst.get(oldestFirst.size() - 1 - index)))
        .toList();
    // long arithmetic: page and limit come from the caller and their sum or product can overflow an int
    int start = (int) Math.min((long) page * limit, all.size());
    int end = (int) Math.min((long) start + limit, all.size());
    List<BackupDto> pageItems = all.subList(start, end);
    return BackupList.builder()
        .backups(pageItems)
        .pageInfo(
            PageInfo.builder()
                .page(page)
                .limit(limit)
                .itemsFound(pageItems.size())
                .totalItems((long) all.size())
                .totalPages((int) (((long) all.size() + limit - 1) / limit))
                .build())
        .build();
  }

  /** Deletes one backup of this table; the backups are never needed by any other operation. */
  public void deleteBackup(String name) {
    backupService.delete(name);
  }

  private static Instant parseWhen(String text, boolean endOfDay) {
    if (text == null || text.isBlank()) {
      return null;
    }
    String value = text.trim();
    try {
      if (value.length() == 10) { // a date only
        LocalDate date = LocalDate.parse(value);
        return (endOfDay ? date.atTime(LocalTime.MAX) : date.atStartOfDay()).toInstant(ZoneOffset.UTC);
      }
      try {
        return OffsetDateTime.parse(value).toInstant();
      } catch (DateTimeParseException noOffset) {
        return LocalDateTime.parse(value).toInstant(ZoneOffset.UTC);
      }
    } catch (DateTimeParseException e) {
      throw new AppException(
          AppError.BIN_TABLE_BAD_REQUEST, "'" + value + "' is not an ISO-8601 date or date-time");
    }
  }

  // ---- helpers shared by the use cases ------------------------------------------------------

  static List<Map<String, String>> valuesOf(List<StoredRow> stored) {
    return stored.stream().map(StoredRow::values).toList();
  }

  /** ETag of the row with the same key, as read in this very apply. */
  static String etagOf(List<StoredRow> stored, Map<String, String> row) {
    return stored.stream()
        .filter(s -> sameKey(s.values(), row))
        .map(StoredRow::etag)
        .findFirst()
        .orElseThrow(() -> new IllegalStateException("The row to write is not in the table"));
  }

  static boolean sameKey(Map<String, String> a, Map<String, String> b) {
    return Rows.sameKey(a, b);
  }

  static boolean hasKey(List<Map<String, String>> rows, Map<String, String> wanted) {
    return rows.stream().anyMatch(row -> sameKey(row, wanted));
  }

  /** The table holds a row with the key of {@code wanted} and every value of it. */
  static boolean containsRow(List<Map<String, String>> rows, Map<String, String> wanted) {
    return rows.stream().anyMatch(row -> sameKey(row, wanted) && row.entrySet().containsAll(wanted.entrySet()));
  }
}
