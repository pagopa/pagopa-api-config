package it.gov.pagopa.apiconfig.core.model.bintable;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import it.gov.pagopa.apiconfig.core.bintable.domain.ChangeSet;
import java.util.List;
import java.util.Map;
import javax.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A set of manual changes to single rows, to be analyzed. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ChangeSetRequest {

  @JsonProperty("operations")
  @NotNull
  @Schema(description = "Applied in this order, all or nothing; the position (from 1) is the operation number", required = true)
  private List<Operation> operations;

  public ChangeSet toChangeSet() {
    return new ChangeSet(operations.stream().map(Operation::toDomain).toList());
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Operation {

    @JsonProperty("kind")
    @Schema(description = "insert, update or delete", required = true)
    private String kind;

    @JsonProperty("partition_key")
    @Schema(description = "Key of the row to update or delete")
    private String partitionKey;

    @JsonProperty("row_key")
    @Schema(description = "Key of the row to update or delete")
    private String rowKey;

    @JsonProperty("values")
    @Schema(
        description =
            "insert: BIN, ABI, CIRCUIT, LOW_RANGE, HIGH_RANGE, PRODUCT_CATEGORY (and optionally"
                + " PRODUCT_TYPE, PRODUCT_CODE); update: only the columns to change (the keys cannot"
                + " change); delete: not used")
    private Map<String, String> values;

    ChangeSet.Operation toDomain() {
      return new ChangeSet.Operation(kind, partitionKey, rowKey, values == null ? Map.of() : values);
    }
  }
}
