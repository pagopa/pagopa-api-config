package it.gov.pagopa.apiconfig.core.bintable.domain;

import com.opencsv.CSVReader;
import com.opencsv.CSVReaderBuilder;
import java.io.IOException;
import java.io.StringReader;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Names, metadata and CSV of the backups of the BIN table, in the same format as the {@code binmgr}
 * CLI (port of {@code binmgr/backup.py}) so that backups are interchangeable.
 */
public final class BackupFormat {

  /** Longest file name kept in the {@code source_file} metadata. */
  public static final int MAX_SOURCE_FILE_LENGTH = 255;

  private static final DateTimeFormatter NAME_TIMESTAMP =
      DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
  private static final Pattern NAME =
      Pattern.compile("^([^/]+)/(\\d{8}T\\d{6}Z)_([a-z-]+)\\.csv$");

  private BackupFormat() {}

  /** Operation text is the one of the blob name, so unknown CLI operations can still be listed. */
  public record ParsedName(String table, Instant createdUtc, String operation) {}

  // ---- blob names ---------------------------------------------------------------------------

  /** {@code <table>/<yyyyMMddTHHmmssZ>_<operation>.csv}, time in UTC. */
  public static String blobName(String table, Instant createdUtc, BackupOperation operation) {
    return table + "/" + NAME_TIMESTAMP.format(createdUtc) + "_" + operation.id() + ".csv";
  }

  /** Empty for a blob that is not a backup (a foreign file in the container). */
  public static Optional<ParsedName> parseBlobName(String name) {
    Matcher matcher = NAME.matcher(name);
    if (!matcher.matches()) {
      return Optional.empty();
    }
    Instant created = NAME_TIMESTAMP.parse(matcher.group(2), Instant::from);
    return Optional.of(new ParsedName(matcher.group(1), created, matcher.group(3)));
  }

  // ---- metadata -----------------------------------------------------------------------------

  /**
   * Blob metadata of a new backup. Blob metadata must be ASCII, so free text ({@code label}, {@code
   * source_file}, {@code created_by}) is percent-encoded. An empty value is not guaranteed to be
   * accepted by the Blob service, so {@code label} and {@code source_file} are left out when empty.
   */
  public static Map<String, String> metadata(
      BackupOperation operation,
      int rowCount,
      String sha256,
      String createdBy,
      String toolVersion,
      String table,
      Instant createdUtc,
      String label,
      String sourceFile) {
    Map<String, String> metadata = new LinkedHashMap<>();
    metadata.put("operation", operation.id());
    metadata.put("row_count", String.valueOf(rowCount));
    metadata.put("sha256", sha256);
    metadata.put("created_by", encode(createdBy));
    metadata.put("tool_version", toolVersion);
    metadata.put("source_table", table);
    metadata.put("created_utc", createdUtc.toString());
    if (label != null && !label.isEmpty()) {
      metadata.put("label", encode(label));
    }
    if (sourceFile != null && !sourceFile.isEmpty()) {
      metadata.put("source_file", encode(sourceFile));
    }
    return metadata;
  }

  /** Reads a listed blob. Tolerant: a missing or malformed key just means "unknown". */
  public static BackupInfo info(String blobName, Map<String, String> metadata) {
    Map<String, String> meta = metadata == null ? new HashMap<>() : metadata;
    Optional<ParsedName> name = parseBlobName(blobName);
    String rowCount = meta.get("row_count");
    return new BackupInfo(
        blobName,
        name.map(ParsedName::createdUtc).orElse(null),
        name.map(ParsedName::operation).orElse(meta.getOrDefault("operation", "")),
        decode(meta.getOrDefault("label", "")),
        decode(meta.getOrDefault("source_file", "")),
        rowCount != null && rowCount.matches("[0-9]+") ? Integer.valueOf(rowCount) : null,
        meta.get("sha256"),
        meta.containsKey("created_by") ? decode(meta.get("created_by")) : null,
        meta.get("source_table"));
  }

  /**
   * The name of the uploaded file as it will be stored: it comes from the user, so only the base
   * name is kept (no path), control characters are dropped and the length is limited.
   */
  public static String sanitizeSourceFile(String originalFilename) {
    if (originalFilename == null) {
      return "";
    }
    String name = originalFilename;
    name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
    name = name.replaceAll("\\p{Cntrl}", "").trim();
    return name.length() > MAX_SOURCE_FILE_LENGTH ? name.substring(0, MAX_SOURCE_FILE_LENGTH) : name;
  }

  // ---- CSV ----------------------------------------------------------------------------------

  /**
   * Reads a backup CSV (the inverse of {@link SnapshotFingerprint#serializeRows}). Rows come back
   * normalized: every schema column is present, {@code ""} when the CSV has no value. Anything
   * that makes the file unusable is {@code RST-E03}: invalid UTF-8, a header without
   * PartitionKey/RowKey, or duplicated (PartitionKey, RowKey) pairs.
   */
  public static List<Map<String, String>> parseRows(byte[] csv) {
    String text = decodeUtf8(csv);
    List<String[]> lines;
    try (CSVReader reader = new CSVReaderBuilder(new StringReader(text)).build()) {
      lines = reader.readAll();
    } catch (IOException | com.opencsv.exceptions.CsvException e) {
      throw new CheckFailedException("RST-E03", "The backup is not a valid CSV");
    }
    if (lines.isEmpty()) {
      throw new CheckFailedException("RST-E03", "The backup is empty: the header is missing");
    }
    List<String> header = List.of(lines.get(0));
    if (!header.containsAll(RangeMath.KEY_COLUMNS)) {
      throw new CheckFailedException("RST-E03", "The backup header has no PartitionKey/RowKey columns");
    }

    List<Map<String, String>> rows = new ArrayList<>();
    Set<List<String>> keys = new LinkedHashSet<>();
    for (String[] fields : lines.subList(1, lines.size())) {
      Map<String, String> row = new LinkedHashMap<>();
      for (int i = 0; i < header.size(); i++) {
        row.put(header.get(i), i < fields.length ? fields[i] : "");
      }
      RangeMath.SCHEMA_COLUMNS.forEach(column -> row.putIfAbsent(column, ""));
      if (!keys.add(List.of(row.get("PartitionKey"), row.get("RowKey")))) {
        throw new CheckFailedException(
            "RST-E03",
            "The backup has the key " + row.get("PartitionKey") + "/" + row.get("RowKey") + " more than once");
      }
      rows.add(row);
    }
    return rows;
  }

  private static String decodeUtf8(byte[] bytes) {
    try {
      return StandardCharsets.UTF_8
          .newDecoder()
          .onMalformedInput(CodingErrorAction.REPORT)
          .onUnmappableCharacter(CodingErrorAction.REPORT)
          .decode(ByteBuffer.wrap(bytes))
          .toString();
    } catch (CharacterCodingException e) {
      throw new CheckFailedException("RST-E03", "The backup is not valid UTF-8");
    }
  }

  /** Percent-encoding like Python's {@code quote(text, safe="")}: a space is %20, never "+". */
  private static String encode(String text) {
    return URLEncoder.encode(text, StandardCharsets.UTF_8)
        .replace("+", "%20")
        .replace("*", "%2A")
        .replace("%7E", "~");
  }

  private static String decode(String text) {
    try {
      // A raw "+" is a literal plus here (encode never produces it): keep it that way.
      return URLDecoder.decode(text.replace("+", "%2B"), StandardCharsets.UTF_8);
    } catch (IllegalArgumentException e) {
      return text; // not our encoding (hand-made blob): show it as it is
    }
  }
}
