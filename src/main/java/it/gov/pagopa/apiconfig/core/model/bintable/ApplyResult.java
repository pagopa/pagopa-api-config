package it.gov.pagopa.apiconfig.core.model.bintable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Outcome of an apply. Once the backup exists the outcome is data, not an HTTP error: a write that
 * stopped halfway says what was and was not written, and which backup is the way back.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ApplyResult {

  @JsonProperty("applied")
  @Schema(description = "False when the plan had nothing to do: nothing was written and no backup was taken", required = true)
  private boolean applied;

  @JsonProperty("completed")
  @Schema(description = "True when every operation was written and the final check passed", required = true)
  private boolean completed;

  @JsonProperty("backup")
  @Schema(description = "Backup taken before the first write; absent when nothing was applied")
  private BackupDto backup;

  @JsonProperty("written")
  @Schema(description = "Operations written", required = true)
  private int written;

  @JsonProperty("failed")
  @Schema(description = "Operations that failed", required = true)
  private int failed;

  @JsonProperty("not_attempted")
  @Schema(description = "Operations skipped because an earlier step failed", required = true)
  private int notAttempted;

  @JsonProperty("failures")
  @Schema(required = true)
  private List<FailedOperation> failures;

  @JsonProperty("verified")
  @Schema(description = "The table was read again and holds what the plan expected", required = true)
  private boolean verified;

  @JsonProperty("warnings")
  @Schema(description = "Non blocking findings of the plan", required = true)
  private List<FindingDto> warnings;

  /** One write that did not happen. */
  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class FailedOperation {

    @JsonProperty("partition_key")
    private String partitionKey;

    @JsonProperty("row_key")
    private String rowKey;

    @JsonProperty("operation")
    @Schema(description = "insert, replace, merge, delete or upsert")
    private String operation;

    @JsonProperty("error")
    private String error;
  }
}
