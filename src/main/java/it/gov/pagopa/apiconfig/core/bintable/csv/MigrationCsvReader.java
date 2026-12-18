package it.gov.pagopa.apiconfig.core.bintable.csv;

import com.opencsv.CSVParserBuilder;
import com.opencsv.CSVReader;
import com.opencsv.CSVReaderBuilder;
import it.gov.pagopa.apiconfig.core.bintable.domain.AddValidator;
import it.gov.pagopa.apiconfig.core.bintable.domain.CheckFailedException;
import it.gov.pagopa.apiconfig.core.bintable.domain.Finding;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the CSV of {@code migrate}: {@code ;}-delimited, UTF-8 (a BOM is accepted), columns {@code
 * BIN;ABI_FROM;ABI_TO}. Every value is kept as text, so leading zeros survive.
 */
public final class MigrationCsvReader {

  public static final List<String> MIGRATE_COLUMNS = List.of("BIN", "ABI_FROM", "ABI_TO");

  private MigrationCsvReader() {}

  /**
   * @return one map per line below the header, values trimmed, {@code ""} for a missing value
   * @throws CheckFailedException MIG-E01 (unreadable or not UTF-8), MIG-E02 (missing column)
   */
  public static List<Map<String, String>> read(InputStream csv) {
    String text;
    try {
      text =
          StandardCharsets.UTF_8
              .newDecoder()
              .onMalformedInput(CodingErrorAction.REPORT)
              .onUnmappableCharacter(CodingErrorAction.REPORT)
              .decode(ByteBuffer.wrap(csv.readAllBytes()))
              .toString();
    } catch (CharacterCodingException | RuntimeException e) {
      throw new CheckFailedException("MIG-E01", "The CSV is not valid UTF-8");
    } catch (IOException e) {
      throw new CheckFailedException("MIG-E01", "The CSV cannot be read");
    }
    if (text.startsWith("﻿")) {
      text = text.substring(1);
    }

    List<String[]> lines;
    try (CSVReader reader =
        new CSVReaderBuilder(new StringReader(text))
            .withCSVParser(new CSVParserBuilder().withSeparator(';').build())
            .build()) {
      lines = reader.readAll();
    } catch (IOException | com.opencsv.exceptions.CsvException e) {
      throw new CheckFailedException("MIG-E01", "The CSV cannot be read");
    }
    if (lines.isEmpty()) {
      throw new CheckFailedException("MIG-E02", "The CSV is empty: the header is missing");
    }

    List<String> header = new ArrayList<>();
    for (String name : lines.get(0)) {
      header.add(name.trim());
    }
    List<Finding> missing = AddValidator.requireColumns(header, MIGRATE_COLUMNS, "MIG-E02");
    if (!missing.isEmpty()) {
      throw new CheckFailedException("MIG-E02", missing.get(0).message());
    }

    List<Map<String, String>> rows = new ArrayList<>();
    for (String[] fields : lines.subList(1, lines.size())) {
      Map<String, String> row = new LinkedHashMap<>();
      for (int i = 0; i < header.size(); i++) {
        if (!header.get(i).isEmpty()) {
          row.put(header.get(i), i < fields.length ? fields[i].trim() : "");
        }
      }
      rows.add(row);
    }
    return rows;
  }
}
