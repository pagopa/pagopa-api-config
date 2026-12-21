package it.gov.pagopa.apiconfig.core.service;

import it.gov.pagopa.apiconfig.core.bintable.domain.AddPlan;
import it.gov.pagopa.apiconfig.core.bintable.domain.AddPlanner;
import it.gov.pagopa.apiconfig.core.bintable.domain.CheckFailedException;
import it.gov.pagopa.apiconfig.core.bintable.domain.Finding;
import it.gov.pagopa.apiconfig.core.bintable.domain.Overlap;
import it.gov.pagopa.apiconfig.core.bintable.domain.SnapshotFingerprint;
import it.gov.pagopa.apiconfig.core.bintable.excel.ExcelReader;
import it.gov.pagopa.apiconfig.core.bintable.infra.BinTableEnvironment;
import it.gov.pagopa.apiconfig.core.bintable.infra.BinTableProperties;
import it.gov.pagopa.apiconfig.core.bintable.port.BinTableReader;
import it.gov.pagopa.apiconfig.core.exception.AppError;
import it.gov.pagopa.apiconfig.core.exception.AppException;
import it.gov.pagopa.apiconfig.core.model.PageInfo;
import it.gov.pagopa.apiconfig.core.model.bintable.AddAnalysis;
import it.gov.pagopa.apiconfig.core.model.bintable.BinTableInfo;
import it.gov.pagopa.apiconfig.core.model.bintable.BinTableRows;
import it.gov.pagopa.apiconfig.core.model.bintable.FindingDto;
import it.gov.pagopa.apiconfig.core.model.bintable.OverlapDto;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * Read-only BIN table operations: browse the table and preview what an Excel file would do. Nothing
 * here writes to Azure.
 */
@Slf4j
@Service
public class BinTableService {

  private final BinTableProperties properties;
  private final BinTableReader reader;

  public BinTableService(BinTableProperties properties, BinTableReader reader) {
    this.properties = properties;
    this.reader = reader;
  }

  public BinTableInfo info() {
    BinTableEnvironment environment = requireConfigured();
    return BinTableInfo.builder()
        .environment(environment.name())
        .tableName(environment.tableName())
        .storageAccount(properties.storageAccount())
        .build();
  }

  /**
   * One page of the table. The table is small (~2300 rows) and Azure Table has no offset, so it is
   * read, filtered and paginated in memory.
   *
   * @param bin prefix of the PartitionKey; ABI: prefix; circuit: any part, ignoring case. A blank
   *     filter means "no filter".
   */
  public BinTableRows rows(String bin, String abi, String circuit, int page, int limit) {
    requireConfigured();
    String binPrefix = trimmed(bin);
    String abiFilter = trimmed(abi);
    String circuitFilter = trimmed(circuit);

    List<Map<String, String>> matching =
        reader.readSnapshot().stream()
            .filter(row -> binPrefix.isEmpty() || value(row, "PartitionKey").startsWith(binPrefix))
            .filter(row -> abiFilter.isEmpty() || value(row, "ABI").startsWith(abiFilter))
            .filter(row -> circuitFilter.isEmpty() || containsIgnoreCase(value(row, "CIRCUIT"), circuitFilter))
            .toList();

    int total = matching.size();
    // long arithmetic: page and limit come from the caller and their sum or product can overflow an int
    int from = (int) Math.min((long) page * limit, total);
    int to = (int) Math.min((long) from + limit, total);
    List<Map<String, String>> pageRows = matching.subList(from, to);
    return BinTableRows.builder()
        .rows(pageRows)
        .pageInfo(
            PageInfo.builder()
                .page(page)
                .limit(limit)
                .itemsFound(pageRows.size())
                .totalItems((long) total)
                .totalPages((int) (((long) total + limit - 1) / limit))
                .build())
        .build();
  }

  /** "LIKE %needle%", case-insensitive: lets the user find "VISA" by typing "vi" or "isa". */
  private static boolean containsIgnoreCase(String text, String needle) {
    return text.toLowerCase(java.util.Locale.ROOT).contains(needle.toLowerCase(java.util.Locale.ROOT));
  }

  /**
   * Dry-run of {@code add}: reads the Excel, plans against the current table and reports. Nothing is
   * stored, the uploaded file is only kept in memory. A file that cannot be read is reported as a
   * rejected analysis (ADD-E01..E03), not as an HTTP error, so the UI shows it like any other check.
   */
  public AddAnalysis analyzeAdd(MultipartFile file, boolean update) {
    requireConfigured();
    BinTableInfo info = info();

    List<Map<String, String>> fileRows;
    try (InputStream in = file.getInputStream()) {
      fileRows = ExcelReader.read(in);
    } catch (CheckFailedException e) {
      log.info("BIN table Excel rejected: {}", e.getCode());
      return rejected(info, update, new Finding(Finding.Level.ERROR, null, e.getMessage(), e.getCode()));
    } catch (IOException e) {
      log.info("BIN table Excel rejected: {}", "ADD-E01");
      return rejected(info, update, new Finding(Finding.Level.ERROR, null, "The file cannot be read", "ADD-E01"));
    }

    List<Map<String, String>> table = reader.readSnapshot();
    AddPlan plan = AddPlanner.plan(fileRows, table, update);
    log.info(
        "BIN table add analysis: {} rows, {} errors, {} to insert",
        fileRows.size(),
        plan.findings().stream().filter(Finding::isError).count(),
        plan.toInsert().size());
    return toAnalysis(info, SnapshotFingerprint.fingerprint(table), update, plan, fileRows);
  }

  private BinTableEnvironment requireConfigured() {
    if (!properties.isConfigured()) {
      throw new AppException(AppError.BIN_TABLE_NOT_CONFIGURED);
    }
    return properties.environment().orElseThrow(() -> new AppException(AppError.BIN_TABLE_NOT_CONFIGURED));
  }

  private static AddAnalysis rejected(BinTableInfo info, boolean update, Finding error) {
    return AddAnalysis.builder()
        .info(info)
        .accepted(false)
        .update(update)
        .toInsert(List.of())
        .insertRows(List.of())
        .toDelete(List.of())
        .abisReplaced(List.of())
        .errors(List.of(toDto(error)))
        .warnings(List.of())
        .summaryByCode(Map.of(error.code(), 1))
        .overlaps(List.of())
        .build();
  }

  private static AddAnalysis toAnalysis(
      BinTableInfo info, String fingerprint, boolean update, AddPlan plan, List<Map<String, String>> fileRows) {
    List<FindingDto> errors = new ArrayList<>();
    List<FindingDto> warnings = new ArrayList<>();
    Map<String, Integer> summary = new TreeMap<>();
    for (Finding finding : plan.findings()) {
      (finding.isError() ? errors : warnings).add(toDto(finding, binOfRow(finding.row(), fileRows)));
      if (finding.code() != null) {
        summary.merge(finding.code(), 1, Integer::sum);
      }
    }
    return AddAnalysis.builder()
        .info(info)
        .fingerprint(fingerprint)
        .accepted(!plan.hasErrors())
        .update(update)
        .toInsert(plan.toInsert())
        .insertRows(plan.insertRows())
        .toDelete(plan.toDelete())
        .abisReplaced(plan.abisReplaced())
        .errors(errors)
        .warnings(warnings)
        .summaryByCode(summary)
        .overlaps(plan.overlaps().stream().map(BinTableService::toDto).toList())
        .build();
  }

  private static FindingDto toDto(Finding finding) {
    return toDto(finding, null);
  }

  private static FindingDto toDto(Finding finding, String bin) {
    return FindingDto.builder()
        .code(finding.code())
        .row(finding.row())
        .bin(bin)
        .message(finding.message())
        .build();
  }

  /** BIN of a spreadsheet line (header = line 1), or null when the finding is not tied to a row or the row has none. */
  private static String binOfRow(Integer line, List<Map<String, String>> fileRows) {
    if (line == null || line < 2 || line - 2 >= fileRows.size()) {
      return null;
    }
    String bin = fileRows.get(line - 2).get("BIN");
    return bin == null || bin.isBlank() ? null : bin.trim();
  }

  static OverlapDto toDto(Overlap overlap) {
    return OverlapDto.builder()
        .row(overlap.row())
        .bin(overlap.bin())
        .paddedBin(overlap.paddedBin())
        .lowRange(overlap.low())
        .highRange(overlap.high())
        .abi(overlap.abi())
        .conflicts(
            overlap.conflicts().stream()
                .map(
                    c ->
                        OverlapDto.Conflict.builder()
                            .source(c.source())
                            .fileRow(c.fileRow())
                            .partitionKey(c.partitionKey())
                            .rowKey(c.rowKey())
                            .abi(c.abi())
                            .lowRange(c.low())
                            .highRange(c.high())
                            .build())
                .toList())
        .build();
  }

  private static String trimmed(String filter) {
    return filter == null ? "" : filter.trim();
  }

  /** Trimmed value of a column, {@code ""} when the row lacks it (legacy rows). */
  private static String value(Map<String, String> row, String column) {
    String value = row.get(column);
    return value == null ? "" : value.trim();
  }
}
