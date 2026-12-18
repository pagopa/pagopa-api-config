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

/** Outcome of the analysis of a restore (the dry-run): nothing is written. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class RestoreAnalysis {

  /** What the user must remember about backups; the same text as the CLI report. */
  public static final String NOTE =
      "Backups of add, add-update, migrate, pre-restore and row-edit hold the table as it was BEFORE"
          + " that operation: restoring one undoes the operation. Backups of type manual hold the"
          + " table as it was when they were taken.";

  @JsonProperty("info")
  @Schema(required = true)
  private BinTableInfo info;

  @JsonProperty("fingerprint")
  @Schema(description = "sha256 of the canonical CSV of the table that was analysed", required = true)
  private String fingerprint;

  @JsonProperty("backup")
  @Schema(required = true)
  private BackupDto backup;

  @JsonProperty("accepted")
  @Schema(description = "False when a blocking error exists (RST-E04): nothing would be written", required = true)
  private boolean accepted;

  @JsonProperty("to_insert")
  @Schema(description = "Rows in the backup and not in the table", required = true)
  private List<Map<String, String>> toInsert;

  @JsonProperty("to_replace")
  @Schema(description = "Rows in both with different content (backup version)", required = true)
  private List<Map<String, String>> toReplace;

  @JsonProperty("to_delete")
  @Schema(description = "Rows in the table and not in the backup", required = true)
  private List<Map<String, String>> toDelete;

  @JsonProperty("unchanged")
  @Schema(description = "Rows already equal to the backup, not written", required = true)
  private int unchanged;

  @JsonProperty("errors")
  @Schema(required = true)
  private List<FindingDto> errors;

  @JsonProperty("warnings")
  @Schema(description = "RST-W01 and RST-W02", required = true)
  private List<FindingDto> warnings;

  @JsonProperty("note")
  @Schema(description = "How to read a backup", required = true)
  private String note;
}
