package it.gov.pagopa.apiconfig.core.bintable.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class RangeMathTest {

  private static Map<String, String> row(String low, String high) {
    return Map.of("LOW_RANGE", low, "HIGH_RANGE", high);
  }

  @Test
  void padBinPadsWithZerosOnTheRightUpTo19Characters() {
    assertEquals("4023600000000000000", RangeMath.padBin("402360"));
    assertEquals("4023600000000000000", RangeMath.padBin("4023600000000000000"));
  }

  @Test
  void toNumberAcceptsOnlyAsciiDigitsAndKeepsLeadingZeros() {
    assertEquals(Optional.of(new BigInteger("402360")), RangeMath.toNumber(" 0402360 "));
    assertEquals(Optional.empty(), RangeMath.toNumber("402360.0"));
    assertEquals(Optional.empty(), RangeMath.toNumber("4.0236e+18"));
    assertEquals(Optional.empty(), RangeMath.toNumber(""));
    assertEquals(Optional.empty(), RangeMath.toNumber(null));
    // Arabic-Indic digits are digits for Character.isDigit but not for the Python rule we port.
    assertEquals(Optional.empty(), RangeMath.toNumber("٤٠"));
  }

  @Test
  void fitsInLongStopsAtLongMaxValueWithoutThrowing() {
    assertTrue(RangeMath.fitsInLong("9223372036854775807"));
    assertFalse(RangeMath.fitsInLong("9223372036854775808"));
    assertFalse(RangeMath.fitsInLong("99999999999999999999")); // 20 digits: Long.parseLong would throw
    assertFalse(RangeMath.fitsInLong("abc"));
  }

  @Test
  void rangeContainsComparesNumbersNotStrings() {
    // Leading zero: as a number it is 402360000000000000, still below the padded BIN.
    assertTrue(
        RangeMath.rangeContains(
            row("0402360000000000000", "4023609999999999999"), "4023600000000000000"));
    assertFalse(
        RangeMath.rangeContains(
            row("4023610000000000000", "4023619999999999999"), "4023600000000000000"));
    // Bounds are inclusive.
    assertTrue(
        RangeMath.rangeContains(
            row("4023600000000000000", "4023600000000000000"), "4023600000000000000"));
  }

  @Test
  void rangeContainsNeverMatchesUnparseableOrMissingRanges() {
    assertFalse(RangeMath.rangeContains(row("x", "4023609999999999999"), "4023600000000000000"));
    assertFalse(
        RangeMath.rangeContains(
            Map.of("LOW_RANGE", "4023600000000000000"), "4023600000000000000"));
  }

  @Test
  void rangesOverlapIsInclusiveOnBothEnds() {
    assertTrue(RangeMath.rangesOverlap(row("1", "5"), row("5", "9")));
    assertFalse(RangeMath.rangesOverlap(row("1", "4"), row("5", "9")));
    assertFalse(RangeMath.rangesOverlap(row("1", "4"), row("x", "9")));
  }

  @Test
  void columnsMorePreciseThanBinFlagsDigitsAfterTheBinThatAreNotPadding() {
    assertEquals(
        List.of("LOW_RANGE", "HIGH_RANGE"),
        RangeMath.columnsMorePreciseThanBin(
            "401820", "4018202080000000000", "4018202089999999999"));
    assertEquals(
        List.of(),
        RangeMath.columnsMorePreciseThanBin(
            "402360", "4023600000000000000", "4023609999999999999"));
  }

  @Test
  void binsEndingWithZeroOrNineAreNotFlaggedByTheirOwnLastDigit() {
    assertEquals(
        List.of(),
        RangeMath.columnsMorePreciseThanBin(
            "370249", "3702490000000000000", "3702499999999999999"));
    // A wider range than the BIN is fine.
    assertEquals(
        List.of(),
        RangeMath.columnsMorePreciseThanBin(
            "370000", "3700000000000000000", "3702459999999999999"));
  }
}
