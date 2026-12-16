package it.gov.pagopa.apiconfig.core.model.bintable;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import it.gov.pagopa.apiconfig.core.bintable.domain.ChangeSet;
import java.util.List;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A set of manual changes to apply, with the fingerprint of the analysis it was checked against. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ChangeSetApplyRequest {

  @JsonProperty("operations")
  @NotNull
  @Schema(required = true)
  private List<ChangeSetRequest.Operation> operations;

  @JsonProperty("fingerprint")
  @NotBlank
  @Schema(description = "Fingerprint returned by the analysis of the same operations", required = true)
  private String fingerprint;

  @JsonProperty("label")
  @Schema(description = "Free text stored with the backup (max 200 characters)")
  private String label;

  public ChangeSet toChangeSet() {
    return new ChangeSetRequest(operations).toChangeSet();
  }
}
