package it.gov.pagopa.apiconfig.core.model.bintable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import it.gov.pagopa.apiconfig.core.bintable.domain.BackupInfo;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A stored backup of the BIN table. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class BackupDto {

  @JsonProperty("blob_name")
  @Schema(description = "Name to give to restore", required = true)
  private String blobName;

  @JsonProperty("created_utc")
  @Schema(description = "ISO-8601 instant, UTC", required = true)
  private String createdUtc;

  @JsonProperty("operation")
  @Schema(description = "add, add-update, migrate, manual, pre-restore or row-edit", required = true)
  private String operation;

  @JsonProperty("label")
  @Schema(description = "Free text given when the backup was taken, empty if none", required = true)
  private String label;

  @JsonProperty("source_file")
  @Schema(description = "Name of the Excel (add) or CSV (migrate) the change started from, empty if none", required = true)
  private String sourceFile;

  @JsonProperty("row_count")
  @Schema(description = "Rows of the table when the backup was taken")
  private Integer rowCount;

  @JsonProperty("created_by")
  private String createdBy;

  public static BackupDto of(BackupInfo info) {
    return BackupDto.builder()
        .blobName(info.blobName())
        .createdUtc(info.createdUtc() == null ? null : info.createdUtc().toString())
        .operation(info.operation())
        .label(info.label())
        .sourceFile(info.sourceFile())
        .rowCount(info.rowCount())
        .createdBy(info.createdBy())
        .build();
  }
}
