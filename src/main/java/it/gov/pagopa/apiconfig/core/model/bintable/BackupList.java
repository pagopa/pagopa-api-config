package it.gov.pagopa.apiconfig.core.model.bintable;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import it.gov.pagopa.apiconfig.core.model.PageInfo;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One page of the backups of the table of this environment, newest first. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BackupList {

  @JsonProperty("backups")
  @Schema(required = true)
  private List<BackupDto> backups;

  @JsonProperty("page_info")
  @Schema(required = true)
  private PageInfo pageInfo;
}
