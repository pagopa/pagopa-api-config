package it.gov.pagopa.apiconfig.core.bintable.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AddValidatorTest {

  private static Map<String, String> row(String bin, String abi, String low, String high) {
    return Map.of("BIN", bin, "ABI", abi, "LOW_RANGE", low, "HIGH_RANGE", high);
  }

  private static Map<String, String> validRow(String bin) {
    return row(bin, "07601", bin + "0".repeat(19 - bin.length()), bin + "9".repeat(19 - bin.length()));
  }

  /** "CODE@row" of every finding, to compare codes and row numbers at a glance. */
  private static List<String> codes(List<Finding> findings) {
    return findings.stream().map(f -> f.code() + "@" + f.row()).toList();
  }

  @Test
  void requireColumnsReportsAllMissingColumnsInOneFindingWithoutRow() {
    List<Finding> findings =
        AddValidator.requireColumns(List.of("BIN"), List.of("BIN", "ABI", "CIRCUIT"), "ADD-E02");
    assertEquals(List.of("ADD-E02@null"), codes(findings));
    assertTrue(findings.get(0).message().contains("ABI, CIRCUIT"));
    assertEquals(List.of(), AddValidator.requireColumns(List.of("BIN"), List.of("BIN"), "ADD-E02"));
  }

  @Test
  void binMustBeDigitsAndAtMostEightLongAndAbiMustNotBeEmpty() {
    List<Map<String, String>> rows =
        List.of(
            row("40236x", "07601", "", ""), // line 2
            row("402360123", "07601", "", ""), // line 3
            row("402360", "", "", "")); // line 4
    assertEquals(
        List.of("ADD-E04@2", "ADD-E05@3", "ADD-E06@4"), codes(AddValidator.checkBinColumns(rows)));
  }

  @Test
  void rowsWithBlankBinAreIgnoredButStillCountForRowNumbers() {
    List<Map<String, String>> rows = List.of(row("", "", "", ""), row("40236x", "07601", "", ""));
    assertEquals(List.of("ADD-E04@3"), codes(AddValidator.checkBinColumns(rows)));
  }

  @Test
  void rangesMustBePlainDigitsExactly19LongAndNotAboveLongMax() {
    List<Map<String, String>> rows =
        List.of(
            row("402360", "1", "402360.0", "4023609999999999999"), // E07 line 2
            row("402361", "1", "", "4023619999999999999"), // E07 line 3
            row("402362", "1", "402362", "4023629999999999999"), // E08 line 4
            row("402363", "1", "4023630000000000000", "40236399999999999999"), // E08 line 5
            row("93", "1", "9300000000000000000", "9399999999999999999")); // E09 x2 line 6
    assertEquals(
        List.of("ADD-E07@2", "ADD-E07@3", "ADD-E08@4", "ADD-E08@5", "ADD-E09@6", "ADD-E09@6"),
        codes(AddValidator.checkRangeColumns(rows, "LOW_RANGE", "HIGH_RANGE", "BIN")));
  }

  @Test
  void aValidLongMaxIsAcceptedByTheRangeColumnsCheck() {
    List<Map<String, String>> rows =
        List.of(row("92233720", "1", "9223372000000000000", "9223372036854775807"));
    assertEquals(
        List.of(), codes(AddValidator.checkRangeColumns(rows, "LOW_RANGE", "HIGH_RANGE", "BIN")));
  }

  @Test
  void lowGreaterThanHighIsReportedOnlyWhenBothValuesAreValid() {
    List<Map<String, String>> rows =
        List.of(row("402360", "1", "4023619999999999999", "4023609999999999999"));
    assertEquals(
        List.of("ADD-E10@2"),
        codes(AddValidator.checkRangeColumns(rows, "LOW_RANGE", "HIGH_RANGE", "BIN")));
  }

  @Test
  void rangeColumnsCheckSkipsRowsWithBlankBin() {
    List<Map<String, String>> rows = List.of(row("", "", "", ""));
    assertEquals(
        List.of(), codes(AddValidator.checkRangeColumns(rows, "LOW_RANGE", "HIGH_RANGE", "BIN")));
  }

  @Test
  void rangeMoreSpecificThanTheBinIsReportedForEachColumn() {
    List<Map<String, String>> rows =
        List.of(
            row("401820", "1", "4018202080000000000", "4018202089999999999"), // E11 x2 line 2
            validRow("370249")); // valid, BIN ends with 9
    assertEquals(
        List.of("ADD-E11@2", "ADD-E11@2"), codes(AddValidator.checkRangePrecision(rows)));
  }

  @Test
  void precisionCheckSkipsRowsThatAlreadyHaveAnotherError() {
    List<Map<String, String>> rows =
        List.of(row("40236x", "1", "4023600000000000000", "4023609999999999999"), row("402360", "1", "402360", "x"));
    assertEquals(List.of(), codes(AddValidator.checkRangePrecision(rows)));
  }

  @Test
  void aRowWithDataButNoBinIsE14AndNamesTheFilledColumns() {
    List<Map<String, String>> rows =
        List.of(
            row("", "22222", "", ""), // line 2
            row("", "", "4023600000000000000", ""), // line 3
            row(" ", "", "", "4023609999999999999"), // line 4
            row("", " ", "", "")); // blank line: ignored
    List<Finding> findings = AddValidator.checkBinColumns(rows);
    assertEquals(List.of("ADD-E14@2", "ADD-E14@3", "ADD-E14@4"), codes(findings));
    assertEquals("BIN is empty but ABI is filled", findings.get(0).message());
  }
}
