package it.gov.pagopa.apiconfig.core.bintable.domain;

import java.util.List;
import java.util.Map;

/**
 * A set of manual changes to single rows, applied together (all or nothing).
 *
 * @param operations in the order they are simulated; the 1-based position is the "operation number"
 *     findings refer to
 */
public record ChangeSet(List<Operation> operations) {

  /**
   * One change.
   *
   * @param kind {@code insert}, {@code update} or {@code delete}
   * @param partitionKey key of the row to update or delete ({@code null} for an insert)
   * @param rowKey same as above
   * @param values insert: the columns of a PSP file row (BIN, ABI, CIRCUIT, LOW_RANGE, HIGH_RANGE,
   *     PRODUCT_CATEGORY, optionally PRODUCT_TYPE and PRODUCT_CODE); update: the columns to change;
   *     delete: ignored
   */
  public record Operation(String kind, String partitionKey, String rowKey, Map<String, String> values) {}
}
