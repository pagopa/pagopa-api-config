package it.gov.pagopa.apiconfig.core.model.bintable;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Where the BIN table lives: shown to the user before any operation so the target is never ambiguous. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BinTableInfo {

  @JsonProperty("environment")
  @Schema(description = "Environment served by this API-Config instance", example = "UAT", required = true)
  private String environment;

  @JsonProperty("table_name")
  @Schema(description = "Azure table with the BIN ranges", example = "pagopauweuafmsaissuerrangetable", required = true)
  private String tableName;

  @JsonProperty("storage_account")
  @Schema(description = "Storage account holding the table (never the key)", example = "pagopauweuafmsa", required = true)
  private String storageAccount;
}
