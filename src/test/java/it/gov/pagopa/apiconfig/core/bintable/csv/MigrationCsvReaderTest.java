package it.gov.pagopa.apiconfig.core.bintable.csv;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import it.gov.pagopa.apiconfig.core.bintable.domain.CheckFailedException;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MigrationCsvReaderTest {

  private static List<Map<String, String>> read(String csv) {
    return MigrationCsvReader.read(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  void readsASemicolonCsvWithBom() {
    List<Map<String, String>> rows = read("﻿BIN;ABI_FROM;ABI_TO\n402360;07601;08000\n");

    assertEquals(1, rows.size());
    assertEquals("08000", rows.get(0).get("ABI_TO"));
  }

  @Test
  void keepsTheLeadingZerosOfTheBinAndTrimsTheValues() {
    List<Map<String, String>> rows = read("BIN;ABI_FROM;ABI_TO\n 0123 ; 07601 ;08000\n");

    assertEquals("0123", rows.get(0).get("BIN"));
    assertEquals("07601", rows.get(0).get("ABI_FROM"));
  }

  @Test
  void aMissingColumnIsMigE02() {
    CheckFailedException failure = assertThrows(CheckFailedException.class, () -> read("BIN;ABI_FROM\n1;2\n"));

    assertEquals("MIG-E02", failure.getCode());
  }

  @Test
  void anInvalidUtf8FileIsMigE01() {
    byte[] bad = {'B', 'I', 'N', ';', (byte) 0xff, (byte) 0xfe};

    CheckFailedException failure =
        assertThrows(CheckFailedException.class, () -> MigrationCsvReader.read(new ByteArrayInputStream(bad)));

    assertEquals("MIG-E01", failure.getCode());
  }

  @Test
  void aShortLineGetsEmptyValues() {
    List<Map<String, String>> rows = read("BIN;ABI_FROM;ABI_TO\n402360\n");

    assertEquals("", rows.get(0).get("ABI_TO"));
  }
}
