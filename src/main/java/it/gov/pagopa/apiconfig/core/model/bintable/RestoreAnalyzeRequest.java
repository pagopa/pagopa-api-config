package it.gov.pagopa.apiconfig.core.model.bintable;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import javax.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Request of the analysis of a restore. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RestoreAnalyzeRequest {

  @JsonProperty("backup_name")
  @NotBlank
  @Schema(description = "Blob name from the list of backups, or just yyyyMMddTHHmmssZ_operation.csv", required = true)
  private String backupName;
}
