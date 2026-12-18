package it.gov.pagopa.apiconfig.core.model.bintable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Range of a file row and the ranges that collide with it; 19-digit values are strings. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OverlapDto {

  @JsonProperty("row")
  @Schema(description = "Line of the Excel file", required = true)
  private int row;

  @JsonProperty("bin")
  @Schema(required = true)
  private String bin;

  @JsonProperty("padded_bin")
  @Schema(description = "BIN extended to 19 digits with zeros, as afm-calculator looks it up", required = true)
  private String paddedBin;

  @JsonProperty("low_range")
  @Schema(required = true)
  private String lowRange;

  @JsonProperty("high_range")
  @Schema(required = true)
  private String highRange;

  @JsonProperty("abi")
  @Schema(required = true)
  private String abi;

  @JsonProperty("conflicts")
  @Schema(required = true)
  private List<Conflict> conflicts;

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Conflict {

    @JsonProperty("source")
    @Schema(description = "table = row already stored; file = earlier row of the same file", allowableValues = {"table", "file"}, required = true)
    private String source;

    @JsonProperty("file_row")
    @Schema(description = "Line of the file when source is file")
    private Integer fileRow;

    @JsonProperty("partition_key")
    private String partitionKey;

    @JsonProperty("row_key")
    private String rowKey;

    @JsonProperty("abi")
    private String abi;

    @JsonProperty("low_range")
    private String lowRange;

    @JsonProperty("high_range")
    private String highRange;
  }
}
