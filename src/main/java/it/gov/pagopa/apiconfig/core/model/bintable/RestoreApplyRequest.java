package it.gov.pagopa.apiconfig.core.model.bintable;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import javax.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Request of a restore. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RestoreApplyRequest {

  @JsonProperty("backup_name")
  @NotBlank
  @Schema(required = true)
  private String backupName;

  @JsonProperty("fingerprint")
  @NotBlank
  @Schema(description = "Fingerprint returned by the analysis of the same backup", required = true)
  private String fingerprint;

  @JsonProperty("label")
  @Schema(description = "Free text stored with the pre-restore backup (max 200 characters)")
  private String label;
}
