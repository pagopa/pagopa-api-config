package it.gov.pagopa.apiconfig.core.model.bintable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import it.gov.pagopa.apiconfig.core.bintable.domain.MigratePlan;
import java.util.List;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Outcome of the analysis of a migrate CSV (the dry-run): nothing is written. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class MigrateAnalysis {

  @JsonProperty("info")
  @Schema(required = true)
  private BinTableInfo info;

  @JsonProperty("fingerprint")
  @Schema(description = "sha256 of the canonical CSV of the table that was analysed; absent when the file could not be read")
  private String fingerprint;

  @JsonProperty("accepted")
  @Schema(description = "False when any blocking error exists: the whole file is rejected", required = true)
  private boolean accepted;

  @JsonProperty("updates")
  @Schema(description = "Rows whose ABI would change", required = true)
  private List<MigrateUpdate> updates;

  @JsonProperty("not_found")
  @Schema(description = "MIG-W01: BINs that are not in the table", required = true)
  private List<MigrateNotFound> notFound;

  @JsonProperty("abi_mismatches")
  @Schema(description = "MIG-W02: rows whose ABI is not ABI_FROM, left untouched", required = true)
  private List<MigrateAbiMismatch> abiMismatches;

  @JsonProperty("multi_row")
  @Schema(description = "MIG-W03: BINs shared by several rows", required = true)
  private List<MigrateMultiRow> multiRow;

  @JsonProperty("range_events")
  @Schema(description = "MIG-W04: BINs outside their own range or also covered by other rows", required = true)
  private List<MigrateRangeEvent> rangeEvents;

  @JsonProperty("errors")
  @Schema(required = true)
  private List<FindingDto> errors;

  @JsonProperty("warnings")
  @Schema(description = "Findings with a message (MIG-W03, MIG-W05)", required = true)
  private List<FindingDto> warnings;

  @JsonProperty("summary_by_code")
  @Schema(description = "Number of findings per code, MIG-W01/W02/W04 counted from their sections", required = true)
  private Map<String, Integer> summaryByCode;

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class MigrateUpdate {
    @JsonProperty("bin") private String bin;
    @JsonProperty("partition_key") private String partitionKey;
    @JsonProperty("row_key") private String rowKey;
    @JsonProperty("abi_from") private String abiFrom;
    @JsonProperty("abi_to") private String abiTo;
    @JsonProperty("row") @Schema(description = "Line of the CSV (header = 1)") private int row;

    public static MigrateUpdate of(MigratePlan.Update u) {
      return new MigrateUpdate(u.bin(), u.partitionKey(), u.rowKey(), u.abiFrom(), u.abiTo(), u.row());
    }
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class MigrateNotFound {
    @JsonProperty("bin") private String bin;
    @JsonProperty("expected_abi") private String expectedAbi;
    @JsonProperty("row") private int row;

    public static MigrateNotFound of(MigratePlan.NotFound n) {
      return new MigrateNotFound(n.bin(), n.expectedAbi(), n.row());
    }
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class MigrateAbiMismatch {
    @JsonProperty("bin") private String bin;
    @JsonProperty("expected_abi") private String expectedAbi;
    @JsonProperty("actual_abi") private String actualAbi;
    @JsonProperty("partition_key") private String partitionKey;
    @JsonProperty("row_key") private String rowKey;
    @JsonProperty("row") private int row;

    public static MigrateAbiMismatch of(MigratePlan.AbiMismatch m) {
      return new MigrateAbiMismatch(m.bin(), m.expectedAbi(), m.actualAbi(), m.partitionKey(), m.rowKey(), m.row());
    }
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class MigrateMultiRow {
    @JsonProperty("bin") private String bin;
    @JsonProperty("total") private int total;
    @JsonProperty("updated") private int updated;

    public static MigrateMultiRow of(MigratePlan.MultiRow m) {
      return new MigrateMultiRow(m.bin(), m.total(), m.updated());
    }
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class MigrateRowSummary {
    @JsonProperty("partition_key") private String partitionKey;
    @JsonProperty("row_key") private String rowKey;
    @JsonProperty("low_range") private String lowRange;
    @JsonProperty("high_range") private String highRange;
    @JsonProperty("abi") private String abi;

    public static MigrateRowSummary of(MigratePlan.RowSummary r) {
      return new MigrateRowSummary(r.partitionKey(), r.rowKey(), r.low(), r.high(), r.abi());
    }
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class MigrateRangeEvent {
    @JsonProperty("bin") private String bin;
    @JsonProperty("padded_bin") private String paddedBin;
    @JsonProperty("source") private MigrateRowSummary source;
    @JsonProperty("source_in_range") private boolean sourceInRange;
    @JsonProperty("additional") private List<MigrateRowSummary> additional;

    public static MigrateRangeEvent of(MigratePlan.RangeEvent e) {
      return new MigrateRangeEvent(
          e.bin(),
          e.paddedBin(),
          MigrateRowSummary.of(e.source()),
          e.sourceInRange(),
          e.additional().stream().map(MigrateRowSummary::of).toList());
    }
  }
}
