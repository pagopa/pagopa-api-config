package it.gov.pagopa.apiconfig.core.bintable.domain;

import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;

/** Ordering of table rows, shared by the Azure reader and the canonical serialization. */
public final class Rows {

  /**
   * Rows ordered by (PartitionKey, RowKey). Compared by Unicode code point, like Python does for
   * str, so the Java order equals the order of the CLI backups.
   */
  public static final Comparator<Map<String, String>> KEY_ORDER =
      Comparator.comparing((Map<String, String> r) -> r.getOrDefault("PartitionKey", ""), Rows::compareCodePoints)
          .thenComparing(r -> r.getOrDefault("RowKey", ""), Rows::compareCodePoints);

  private Rows() {}

  /** Python compares strings by code point; String.compareTo compares UTF-16 units. */
  public static int compareCodePoints(String a, String b) {
    return Arrays.compare(a.codePoints().toArray(), b.codePoints().toArray());
  }
}
