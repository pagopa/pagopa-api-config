package it.gov.pagopa.apiconfig.core.model.bintable;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Request of a manual backup. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class BackupRequest {

  @JsonProperty("label")
  @Schema(description = "Free text stored with the backup (max 200 characters)")
  private String label;
}
