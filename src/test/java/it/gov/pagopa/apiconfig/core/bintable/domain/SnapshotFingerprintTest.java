package it.gov.pagopa.apiconfig.core.bintable.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SnapshotFingerprintTest {

  /** sha256 of the CSV of an empty table, i.e. of the header line alone. */
  private static final String EMPTY_TABLE_SHA256 =
      "ba5433fbfb078928f6b2f3ebcf99d97d747db6a1bc4d1aeaaa0f1ff563670677";

  private static Map<String, String> row(String pk, String rk, String abi) {
    return Map.of("PartitionKey", pk, "RowKey", rk, "ABI", abi);
  }

  @Test
  void anEmptyTableHasAKnownFingerprint() {
    assertEquals(EMPTY_TABLE_SHA256, SnapshotFingerprint.fingerprint(List.of()));
  }

  @Test
  void theFingerprintDoesNotDependOnTheOrderOfTheRows() {
    var a = row("402360", "402360", "07601");
    var b = row("555555", "555555", "99999");

    assertEquals(SnapshotFingerprint.fingerprint(List.of(a, b)), SnapshotFingerprint.fingerprint(List.of(b, a)));
  }

  @Test
  void anyChangeOfTheContentChangesTheFingerprint() {
    String original = SnapshotFingerprint.fingerprint(List.of(row("402360", "402360", "07601")));

    assertNotEquals(original, SnapshotFingerprint.fingerprint(List.of(row("402360", "402360", "07602"))));
    assertNotEquals(original, SnapshotFingerprint.fingerprint(List.of()));
    assertNotEquals(
        original,
        SnapshotFingerprint.fingerprint(List.of(row("402360", "402360", "07601"), row("402361", "402361", "07601"))));
  }

  @Test
  void serializationQuotesOnlyWhenNeededAndSortsRowsByKey() {
    Map<String, String> first = new LinkedHashMap<>();
    first.put("PartitionKey", "b");
    first.put("RowKey", "1");
    first.put("X", "a,b");
    first.put("Y", "say \"hi\"");
    first.put("Z", "line1\nline2");
    first.put("W", "cr\rhere");
    first.put("V", " lead");
    first.put("U", "é€");
    // Rows are sorted by (PartitionKey, RowKey) as text: "10" comes before "2".
    List<Map<String, String>> rows =
        List.of(
            first,
            Map.of("PartitionKey", "a", "RowKey", "2"),
            Map.of("PartitionKey", "a", "RowKey", "10"));

    // CSV with minimal quoting: only fields with a comma, a quote or a line break are quoted.
    String expected =
        "PartitionKey,RowKey,U,V,W,X,Y,Z\n"
            + "a,10,,,,,,\n"
            + "a,2,,,,,,\n"
            + "b,1,é€, lead,\"cr\rhere\",\"a,b\",\"say \"\"hi\"\"\",\"line1\nline2\"\n";
    assertEquals(expected, new String(SnapshotFingerprint.serializeRows(rows), StandardCharsets.UTF_8));
  }

  @Test
  void emptyTableIsJustTheHeader() {
    assertEquals(
        "PartitionKey,RowKey\n",
        new String(SnapshotFingerprint.serializeRows(List.of()), StandardCharsets.UTF_8));
  }
}
