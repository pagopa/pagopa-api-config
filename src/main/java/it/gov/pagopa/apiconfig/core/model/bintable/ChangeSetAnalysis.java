package it.gov.pagopa.apiconfig.core.model.bintable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import it.gov.pagopa.apiconfig.core.bintable.domain.ChangeSetPlan;
import java.util.List;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Outcome of the analysis of a set of manual changes (the dry-run): nothing is written. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ChangeSetAnalysis {

  @JsonProperty("info")
  @Schema(required = true)
  private BinTableInfo info;

  @JsonProperty("fingerprint")
  @Schema(description = "sha256 of the canonical CSV of the table that was analysed", required = true)
  private String fingerprint;

  @JsonProperty("accepted")
  @Schema(description = "False when any blocking error exists: the whole set is rejected", required = true)
  private boolean accepted;

  @JsonProperty("changes")
  @Schema(description = "What would be written; empty when the set is rejected", required = true)
  private List<ChangeDto> changes;

  @JsonProperty("overlaps")
  @Schema(description = "Ranges that collide with the range of an inserted or updated row", required = true)
  private List<OverlapDto> overlaps;

  @JsonProperty("errors")
  @Schema(required = true)
  private List<FindingDto> errors;

  @JsonProperty("warnings")
  @Schema(required = true)
  private List<FindingDto> warnings;

  @JsonProperty("summary_by_code")
  @Schema(required = true)
  private Map<String, Integer> summaryByCode;

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class ChangeDto {
    @JsonProperty("operation") @Schema(description = "Position in the set, from 1", required = true) private int operation;
    @JsonProperty("kind") @Schema(required = true) private String kind;
    @JsonProperty("before") @Schema(description = "Row as stored; absent for an insert") private Map<String, String> before;
    @JsonProperty("after") @Schema(description = "Row as it will be written; absent for a delete") private Map<String, String> after;

    public static ChangeDto of(ChangeSetPlan.Change change) {
      return new ChangeDto(change.operation(), change.kind(), change.before(), change.after());
    }
  }
}
