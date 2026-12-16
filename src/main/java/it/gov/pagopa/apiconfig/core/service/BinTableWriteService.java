package it.gov.pagopa.apiconfig.core.service;

import it.gov.pagopa.apiconfig.core.bintable.domain.AddPlan;
import it.gov.pagopa.apiconfig.core.bintable.domain.AddPlanner;
import it.gov.pagopa.apiconfig.core.bintable.domain.BackupOperation;
import it.gov.pagopa.apiconfig.core.bintable.domain.CheckFailedException;
import it.gov.pagopa.apiconfig.core.bintable.excel.ExcelReader;
import it.gov.pagopa.apiconfig.core.bintable.port.BinTableStore;
import it.gov.pagopa.apiconfig.core.bintable.port.StoredRow;
import it.gov.pagopa.apiconfig.core.bintable.port.TableOperation;
import it.gov.pagopa.apiconfig.core.exception.AppError;
import it.gov.pagopa.apiconfig.core.exception.AppException;
import it.gov.pagopa.apiconfig.core.model.bintable.ApplyResult;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
    return a.get("PartitionKey").equals(b.get("PartitionKey")) && a.get("RowKey").equals(b.get("RowKey"));
  }

  static boolean hasKey(List<Map<String, String>> rows, Map<String, String> wanted) {
    return rows.stream().anyMatch(row -> sameKey(row, wanted));
  }

  /** The table holds a row with the key of {@code wanted} and every value of it. */
  static boolean containsRow(List<Map<String, String>> rows, Map<String, String> wanted) {
    return rows.stream().anyMatch(row -> sameKey(row, wanted) && row.entrySet().containsAll(wanted.entrySet()));
  }
}
