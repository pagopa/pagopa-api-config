package it.gov.pagopa.apiconfig.core.model.bintable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A blocking error or a warning of a plan, with the code of the check that raised it. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class FindingDto {

  @JsonProperty("code")
  @Schema(description = "Code of the check, e.g. ADD-E08 (E = blocking, W = warning)", example = "ADD-E08")
  private String code;

  @JsonProperty("row")
  @Schema(description = "Line of the Excel file (header = 1); absent when not tied to a row")
  private Integer row;

  @JsonProperty("bin")
  @Schema(description = "BIN of the row the finding refers to; absent when not tied to a row or the row has no BIN")
  private String bin;

  @JsonProperty("message")
  @Schema(description = "Human readable message", required = true)
  private String message;
}
