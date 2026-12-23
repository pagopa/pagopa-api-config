package it.gov.pagopa.apiconfig.core.model.bintable;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import it.gov.pagopa.apiconfig.core.model.PageInfo;
import java.util.List;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One page of rows of the BIN table. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BinTableRows {

  @JsonProperty("rows")
  @Schema(
      description =
          "Rows as stored in the table: every property is a string; a legacy row may lack some",
      required = true)
  private List<Map<String, String>> rows;

  @JsonProperty("page_info")
  @Schema(required = true)
  private PageInfo pageInfo;
}
