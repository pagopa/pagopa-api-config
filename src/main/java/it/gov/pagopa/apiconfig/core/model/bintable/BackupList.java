package it.gov.pagopa.apiconfig.core.model.bintable;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** The backups of the table of this environment, oldest first. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BackupList {

  @JsonProperty("backups")
  @Schema(required = true)
  private List<BackupDto> backups;
}
