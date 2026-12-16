package it.gov.pagopa.apiconfig.core.bintable.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Canonical CSV of a table snapshot and its sha256, ported from {@code serialize_rows} of {@code
 * binmgr/backup.py}.
 *
 * <p>The sha256 of this CSV is the table "fingerprint": it is exactly the value a backup taken now
 * would have, so the same content always gives the same bytes, in the CLI and here. Phase 2 uses it
 * to refuse an apply when the table changed after the analysis.
 */
public final class SnapshotFingerprint {

  private SnapshotFingerprint() {}

  /** Lowercase hex sha256 of {@link #serializeRows}. */
  public static String fingerprint(List<Map<String, String>> rows) {
    return sha256(serializeRows(rows));
  }

  /** Lowercase hex sha256 of the bytes (also used to check a downloaded backup). */
  public static String sha256(byte[] bytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is always available on the JVM", e);
    }
  }

  /**
   * UTF-8 CSV: header {@code PartitionKey,RowKey} followed by every other property found (sorted),
   * rows sorted by key, missing properties as empty cells, {@code \n} line ends.
   */
  public static byte[] serializeRows(List<Map<String, String>> rows) {
    TreeSet<String> extra = new TreeSet<>(Rows::compareCodePoints);
    rows.forEach(row -> extra.addAll(row.keySet()));
    extra.removeAll(RangeMath.KEY_COLUMNS);
    List<String> header = new ArrayList<>(RangeMath.KEY_COLUMNS);
    header.addAll(extra);

    List<Map<String, String>> sorted = new ArrayList<>(rows);
    sorted.sort(Rows.KEY_ORDER);

    StringBuilder csv = new StringBuilder();
    appendLine(csv, header);
    for (Map<String, String> row : sorted) {
      appendLine(csv, header.stream().map(name -> row.getOrDefault(name, "")).toList());
    }
    return csv.toString().getBytes(StandardCharsets.UTF_8);
  }

  private static void appendLine(StringBuilder csv, List<String> fields) {
    for (int i = 0; i < fields.size(); i++) {
      if (i > 0) {
        csv.append(',');
      }
      csv.append(quoteIfNeeded(fields.get(i)));
    }
    csv.append('\n');
  }

  /** Python csv QUOTE_MINIMAL: quote only a field with a comma, a quote or a line break. */
  private static String quoteIfNeeded(String field) {
    boolean needsQuotes =
        field.indexOf(',') >= 0 || field.indexOf('"') >= 0 || field.indexOf('\n') >= 0 || field.indexOf('\r') >= 0;
    return needsQuotes ? '"' + field.replace("\"", "\"\"") + '"' : field;
  }
}
