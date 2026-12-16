package it.gov.pagopa.apiconfig.core.model.bintable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Outcome of the analysis of a PSP Excel (the dry-run of add): nothing is written. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class AddAnalysis {

  @JsonProperty("info")
  @Schema(required = true)
  private BinTableInfo info;

  @JsonProperty("fingerprint")
  @Schema(description = "sha256 of the canonical CSV of the table that was analysed (the value a backup taken now would have); absent when the file could not be read")
  private String fingerprint;

  @JsonProperty("accepted")
  @Schema(description = "False when any blocking error exists: the whole file is rejected and nothing would be written", required = true)
  private boolean accepted;

  @JsonProperty("update")
  @Schema(description = "Replace every row of the ABIs present in the file", required = true)
  private boolean update;

  @JsonProperty("to_insert")
  @Schema(required = true)
  private List<Map<String, String>> toInsert;

  @JsonProperty("insert_rows")
  @Schema(description = "Line of the file of each row to insert", required = true)
  private List<Integer> insertRows;

  @JsonProperty("to_delete")
  @Schema(description = "Rows deleted first when update is true", required = true)
  private List<Map<String, String>> toDelete;

  @JsonProperty("abis_replaced")
  @Schema(required = true)
  private List<String> abisReplaced;

  @JsonProperty("errors")
  @Schema(description = "Blocking errors, all reported together", required = true)
  private List<FindingDto> errors;

  @JsonProperty("warnings")
  @Schema(required = true)
  private List<FindingDto> warnings;

  @JsonProperty("summary_by_code")
  @Schema(description = "Number of findings per code", required = true)
  private Map<String, Integer> summaryByCode;

  @JsonProperty("overlaps")
  @Schema(required = true)
  private List<OverlapDto> overlaps;
}
