package it.gov.pagopa.apiconfig.core.service;

import it.gov.pagopa.apiconfig.core.bintable.domain.BackupInfo;
import it.gov.pagopa.apiconfig.core.bintable.domain.BackupOperation;
import it.gov.pagopa.apiconfig.core.bintable.domain.Finding;
import it.gov.pagopa.apiconfig.core.bintable.domain.SnapshotFingerprint;
import it.gov.pagopa.apiconfig.core.bintable.port.BinTableStore;
import it.gov.pagopa.apiconfig.core.bintable.port.BinTableStore.OperationResult;
import it.gov.pagopa.apiconfig.core.bintable.port.StoredRow;
import it.gov.pagopa.apiconfig.core.bintable.port.TableOperation;
import it.gov.pagopa.apiconfig.core.exception.AppError;
import it.gov.pagopa.apiconfig.core.exception.AppException;
import it.gov.pagopa.apiconfig.core.model.bintable.ApplyResult;
import it.gov.pagopa.apiconfig.core.model.bintable.BackupDto;
import it.gov.pagopa.apiconfig.core.model.bintable.FindingDto;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Predicate;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * The one way the table is written. Every operation (add, migrate, restore, manual changes) goes
 * through the same steps, so none of them can skip the safety net:
 *
 * <ol>
 *   <li>the table is read again and must still have the fingerprint the user analysed (409 if not);
 *   <li>the plan is computed again from the same input, so what is written is always what the pure
 *       planner produces now (422 if it has blocking errors);
 *   <li>a plan with nothing to do ends here, no backup;
 *   <li>the backup of that very state is stored: if it fails, nothing is written;
 *   <li>the writes run; a failure is reported, never thrown away: the backup is the way back;
 *   <li>the table is read once more and compared with what the plan expected.
 * </ol>
 */
@Slf4j
@Service
public class ApplyRunner {

  /**
   * What an operation wants to write, already turned into table operations.
   *
   * @param first run first (the deletes of {@code add --update}; the upserts of a restore)
   * @param then run after {@code first} (the inserts of {@code add --update}; the deletes of a restore)
   * @param stopIfFirstFails do not run {@code then} when something of {@code first} failed: after a
   *     failed delete the inserts would mix old and new rows of the same ABI; after failed upserts
   *     the deletes of a restore would leave the table emptier than the backup
   * @param findings the warnings (and errors) of the plan
   * @param hasErrors a blocking error: nothing may be written
   */
  public record WritePlan(
      List<TableOperation> first,
      List<TableOperation> then,
      boolean stopIfFirstFails,
      List<Finding> findings,
      boolean hasErrors) {}

  private final BinTableStore table;
  private final BinTableBackupService backupService;

  public ApplyRunner(BinTableStore table, BinTableBackupService backupService) {
    this.table = table;
    this.backupService = backupService;
  }

  /**
   * @param fingerprint the one returned by the analysis
   * @param sourceFile name of the uploaded file for add/migrate, {@code ""} otherwise
   * @param planner builds the plan from the rows (with ETags) read now
   * @param verifier receives the table read after the writes, true if it is what the plan expected
   */
  public ApplyResult run(
      String fingerprint,
      BackupOperation operation,
      String label,
      String sourceFile,
      Function<List<StoredRow>, WritePlan> planner,
      Predicate<List<Map<String, String>>> verifier) {
    List<StoredRow> stored = table.readStoredRows();
    List<Map<String, String>> before = stored.stream().map(StoredRow::values).toList();
    if (fingerprint == null || !fingerprint.equals(SnapshotFingerprint.fingerprint(before))) {
      log.info("BIN table apply refused: the table changed after the analysis");
      throw new AppException(AppError.BIN_TABLE_CHANGED);
    }

    WritePlan plan = planner.apply(stored);
    if (plan.hasErrors()) {
      TreeSet<String> codes = new TreeSet<>();
      plan.findings().stream().filter(Finding::isError).forEach(f -> codes.add(String.valueOf(f.code())));
      log.info("BIN table apply refused: blocking errors {}", codes);
      throw new AppException(AppError.BIN_TABLE_PLAN_REJECTED, String.join(", ", codes));
    }
    List<FindingDto> warnings = plan.findings().stream().map(ApplyRunner::toDto).toList();
    if (plan.first().isEmpty() && plan.then().isEmpty()) {
      log.info("BIN table apply: nothing to do, no backup taken");
      return ApplyResult.builder()
          .applied(false)
          .completed(true)
          .verified(true)
          .failures(List.of())
          .warnings(warnings)
          .build();
    }

    // The backup is exactly the state that was fingerprint-checked; no write happens before it.
    BackupInfo backup = backupService.createFrom(before, operation, label, sourceFile);

    List<OperationResult> results = new ArrayList<>(table.apply(plan.first()));
    boolean firstFailed = results.stream().anyMatch(r -> !r.ok());
    int notAttempted = 0;
    if (firstFailed && plan.stopIfFirstFails()) {
      notAttempted = plan.then().size();
      log.error("BIN table apply: a first-step write failed, the {} next writes were skipped", notAttempted);
    } else {
      results.addAll(table.apply(plan.then()));
    }

    long failed = results.stream().filter(r -> !r.ok()).count();
    int written = results.size() - (int) failed;
    boolean verified = notAttempted == 0 && failed == 0 && verifier.test(table.readSnapshot());
    boolean completed = failed == 0 && notAttempted == 0 && verified;
    log.info(
        "BIN table apply {}: {} written, {} failed, {} not attempted, verified={}, backup={}",
        operation.id(),
        written,
        failed,
        notAttempted,
        verified,
        backup.blobName());

    return ApplyResult.builder()
        .applied(true)
        .completed(completed)
        .backup(BackupDto.of(backup))
        .written(written)
        .failed((int) failed)
        .notAttempted(notAttempted)
        .failures(
            results.stream()
                .filter(r -> !r.ok())
                .map(
                    r ->
                        ApplyResult.FailedOperation.builder()
                            .partitionKey(r.operation().partitionKey())
                            .rowKey(r.operation().rowKey())
                            .operation(r.operation().getClass().getSimpleName().toLowerCase(java.util.Locale.ROOT))
                            .error(r.error())
                            .build())
                .toList())
        .verified(verified)
        .warnings(warnings)
        .build();
  }

  private static FindingDto toDto(Finding finding) {
    return FindingDto.builder().code(finding.code()).row(finding.row()).message(finding.message()).build();
  }
}
