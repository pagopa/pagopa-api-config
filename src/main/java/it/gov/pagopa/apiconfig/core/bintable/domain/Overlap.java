package it.gov.pagopa.apiconfig.core.bintable.domain;

import java.util.List;

/**
 * Ranges that collide with the range of a row of the file: the data behind the overlap chart.
 * Filled for rows blocked by ADD-E12 (the rows that already own the BIN) and for rows with an
 * ADD-W02 warning (the rows their wider range touches).
 *
 * @param row spreadsheet line of the file row
 * @param paddedBin the BIN extended to 19 digits, as afm-calculator would look it up
 */
public record Overlap(
    int row,
    String bin,
    String paddedBin,
    String low,
    String high,
    String abi,
    List<Conflict> conflicts) {

  /**
   * @param source {@code "table"} for a row already stored, {@code "file"} for an earlier row of
   *     the same file
   * @param fileRow spreadsheet line when {@code source} is {@code "file"}, otherwise {@code null}
   */
  public record Conflict(
      String source,
      Integer fileRow,
      String partitionKey,
      String rowKey,
      String abi,
      String low,
      String high) {}
}
