package it.gov.pagopa.apiconfig.core.bintable.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class BackupFormatTest {

  private static final Instant WHEN = Instant.parse("2026-12-09T10:14:51Z");
  private static final String TABLE = "pagopapweuafmsaissuerrangetable";

  private static Map<String, String> row(String pk, String rk, String abi) {
    Map<String, String> row = new LinkedHashMap<>();
    row.put("PartitionKey", pk);
    row.put("RowKey", rk);
    row.put("ABI", abi);
    return row;
  }

  // ---- blob names ---------------------------------------------------------------------------

  @Test
  void blobNameIsTableSlashUtcTimestampUnderscoreOperation() {
    assertEquals(
        TABLE + "/20261209T101451Z_add-update.csv",
        BackupFormat.blobName(TABLE, WHEN, BackupOperation.ADD_UPDATE));
  }

  @Test
  void parseBlobNameReadsTheNameBack() {
    BackupFormat.ParsedName parsed =
        BackupFormat.parseBlobName(TABLE + "/20261209T101451Z_pre-restore.csv").orElseThrow();

    assertEquals(TABLE, parsed.table());
    assertEquals(WHEN, parsed.createdUtc());
    assertEquals("pre-restore", parsed.operation());
  }

  @Test
  void parseBlobNameIgnoresForeignBlobsAndKeepsUnknownOperations() {
    assertEquals(Optional.empty(), BackupFormat.parseBlobName("readme.txt"));
    assertEquals(Optional.empty(), BackupFormat.parseBlobName(TABLE + "/notes.csv"));
    assertEquals(
        "foo", BackupFormat.parseBlobName(TABLE + "/20261209T101451Z_foo.csv").orElseThrow().operation());
  }

  // ---- metadata -----------------------------------------------------------------------------

  @Test
  void metadataEncodesFreeTextAndOmitsEmptyOnes() {
    Map<String, String> withText =
        BackupFormat.metadata(
            BackupOperation.ADD, 3, "abc", "api-config", "1.0", TABLE, WHEN, "Aggiunta è BIN", "psp è.xlsx");

    assertEquals("Aggiunta%20%C3%A8%20BIN", withText.get("label"));
    assertEquals("psp%20%C3%A8.xlsx", withText.get("source_file"));
    assertEquals("add", withText.get("operation"));
    assertEquals("3", withText.get("row_count"));
    assertEquals("abc", withText.get("sha256"));
    assertEquals(TABLE, withText.get("source_table"));
    assertEquals("2026-12-09T10:14:51Z", withText.get("created_utc"));

    Map<String, String> empty =
        BackupFormat.metadata(BackupOperation.MANUAL, 0, "abc", "api-config", "1.0", TABLE, WHEN, "", "");
    assertFalse(empty.containsKey("label"));
    assertFalse(empty.containsKey("source_file"));
  }

  @Test
  void metadataValuesAreAlwaysAscii() {
    Map<String, String> metadata =
        BackupFormat.metadata(
            BackupOperation.MIGRATE, 1, "abc", "ànna", "1.0", TABLE, WHEN, "日本語", "ファイル.csv");

    metadata.values().forEach(value -> assertTrue(StandardCharsets.US_ASCII.newEncoder().canEncode(value)));
  }

  @Test
  void infoDecodesMetadataAndDefaultsMissingKeys() {
    Map<String, String> metadata =
        BackupFormat.metadata(
            BackupOperation.ADD, 2, "abc", "me", "1.0", TABLE, WHEN, "Aggiunta è BIN", "psp è.xlsx");
    BackupInfo info = BackupFormat.info(TABLE + "/20261209T101451Z_add.csv", metadata);

    assertEquals("Aggiunta è BIN", info.label());
    assertEquals("psp è.xlsx", info.sourceFile());
    assertEquals(2, info.rowCount());
    assertEquals("add", info.operation());
    assertEquals(WHEN, info.createdUtc());
    assertEquals("me", info.createdBy());

    BackupInfo bare = BackupFormat.info(TABLE + "/20261209T101451Z_add.csv", new HashMap<>());
    assertEquals("", bare.label());
    assertEquals("", bare.sourceFile());
    assertNull(bare.rowCount());
    assertNull(bare.sha256());

    Map<String, String> notANumber = Map.of("row_count", "many");
    assertNull(BackupFormat.info(TABLE + "/20261209T101451Z_add.csv", notANumber).rowCount());
  }

  // ---- source file name ---------------------------------------------------------------------

  @Test
  void sanitizeSourceFileKeepsOnlyTheBaseName() {
    assertEquals("bin list.xlsx", BackupFormat.sanitizeSourceFile("C:\\psp\\bin list.xlsx"));
    assertEquals("x.xlsx", BackupFormat.sanitizeSourceFile("../../etc/x.xlsx"));
    assertEquals("abc.xlsx", BackupFormat.sanitizeSourceFile("a\u0000b\nc.xlsx"));
    assertEquals(255, BackupFormat.sanitizeSourceFile("a".repeat(400) + ".xlsx").length());
    assertEquals("", BackupFormat.sanitizeSourceFile(null));
    assertEquals("", BackupFormat.sanitizeSourceFile("   "));
  }

  @Test
  void aNonAsciiFileNameRoundTripsThroughMetadata() {
    String name = BackupFormat.sanitizeSourceFile("elenco è BIN.xlsx");
    Map<String, String> metadata =
        BackupFormat.metadata(BackupOperation.ADD, 1, "abc", "me", "1.0", TABLE, WHEN, "", name);

    assertEquals(name, BackupFormat.info(TABLE + "/20261209T101451Z_add.csv", metadata).sourceFile());
  }

  // ---- CSV ----------------------------------------------------------------------------------

  @Test
  void parseRowsRoundTripsSerializeRowsIncludingQuotedFields() {
    Map<String, String> tricky = row("402360", "402360", "07601");
    tricky.put("CIRCUIT", "VI,\"SA\"\nx");
    byte[] csv = SnapshotFingerprint.serializeRows(List.of(tricky, row("510000", "510000", "03069")));

    List<Map<String, String>> parsed = BackupFormat.parseRows(csv);

    assertEquals(2, parsed.size());
    assertEquals("VI,\"SA\"\nx", parsed.get(0).get("CIRCUIT"));
    assertEquals("03069", parsed.get(1).get("ABI"));
  }

  @Test
  void parseRowsFillsMissingSchemaColumnsWithEmptyStrings() {
    byte[] csv = SnapshotFingerprint.serializeRows(List.of(row("402360", "402360", "07601")));

    Map<String, String> parsed = BackupFormat.parseRows(csv).get(0);

    for (String column : RangeMath.SCHEMA_COLUMNS) {
      assertTrue(parsed.containsKey(column), column);
    }
    assertEquals("", parsed.get("PRODUCT_CODE"));
  }

  @Test
  void parseRowsRejectsDuplicateKeysHeaderWithoutKeysAndInvalidUtf8() {
    byte[] duplicated = "PartitionKey,RowKey,ABI\n1,1,a\n1,1,b\n".getBytes(StandardCharsets.UTF_8);
    byte[] noKeys = "ABI,CIRCUIT\n1,2\n".getBytes(StandardCharsets.UTF_8);
    byte[] notUtf8 = {'P', 'a', 'r', 't', (byte) 0xff, (byte) 0xfe, '\n'};

    for (byte[] bad : List.of(duplicated, noKeys, notUtf8)) {
      CheckFailedException failure = assertThrows(CheckFailedException.class, () -> BackupFormat.parseRows(bad));
      assertEquals("RST-E03", failure.getCode());
    }
  }

  @Test
  void anEmptyTableBackupHasOnlyTheHeaderAndParsesToNoRows() {
    byte[] csv = SnapshotFingerprint.serializeRows(List.of());

    assertEquals(List.of(), BackupFormat.parseRows(csv));
  }
}
