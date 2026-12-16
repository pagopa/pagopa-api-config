package it.gov.pagopa.apiconfig.core.bintable.domain;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Pure helpers on BIN ranges, ported from {@code binmgr/model.py}.
 *
 * <p>afm-calculator pads the first digits of a card to 19 characters and compares them with
 * LOW_RANGE / HIGH_RANGE as NUMBERS (Java {@code long}). Everything here mirrors that, but uses
 * {@link BigInteger} so that an out-of-range value is reported instead of throwing.
 */
public final class RangeMath {

  public static final int RANGE_LENGTH = 19;

  /** afm-calculator maps the ranges to a Java long: a bigger value breaks the load of the table. */
  public static final BigInteger LONG_MAX = BigInteger.valueOf(Long.MAX_VALUE);

  /** Properties every row must carry as a string ({@code ""} when empty): AFM fails on null. */
  public static final List<String> SCHEMA_COLUMNS =
      List.of(
          "ABI",
          "CIRCUIT",
          "HIGH_RANGE",
          "ISSUER_ID",
          "LOW_RANGE",
          "PRODUCT_CATEGORY",
          "PRODUCT_TYPE",
          "PRODUCT_CODE");

  public static final List<String> KEY_COLUMNS = List.of("PartitionKey", "RowKey");

  // [0-9] and not \d: Python's str.isascii() and isdigit() accept ASCII digits only.
  private static final Pattern ASCII_DIGITS = Pattern.compile("[0-9]+");

  private RangeMath() {}

  /** Same as {@code StringUtils.rightPad(bin, 19, '0')} in afm-calculator. */
  public static String padBin(String bin) {
    return padRight(bin, '0');
  }

  /** A LOW_RANGE extended to 19 digits with zeros (only the checks that need it use this). */
  public static String padLow(String low) {
    return padRight(low, '0');
  }

  /** A HIGH_RANGE extended to 19 digits with nines. */
  public static String padHigh(String high) {
    return padRight(high, '9');
  }

  /** Digits-only text to number (leading zeros allowed, like {@code Long.parseLong}), else empty. */
  public static Optional<BigInteger> toNumber(String value) {
    if (value == null) {
      return Optional.empty();
    }
    String text = value.trim();
    return ASCII_DIGITS.matcher(text).matches()
        ? Optional.of(new BigInteger(text))
        : Optional.empty();
  }

  public static boolean fitsInLong(String value) {
    return toNumber(value).map(number -> number.compareTo(LONG_MAX) <= 0).orElse(false);
  }

  /**
   * True if {@code LOW_RANGE <= paddedBin <= HIGH_RANGE} compared as numbers. A row whose range is
   * missing or not numeric never matches (afm-calculator would not match it either).
   */
  public static boolean rangeContains(Map<String, String> row, String paddedBin) {
    Optional<BigInteger> low = toNumber(row.get("LOW_RANGE"));
    Optional<BigInteger> high = toNumber(row.get("HIGH_RANGE"));
    Optional<BigInteger> number = toNumber(paddedBin);
    return low.isPresent()
        && high.isPresent()
        && number.isPresent()
        && low.get().compareTo(number.get()) <= 0
        && number.get().compareTo(high.get()) <= 0;
  }

  /** True if the numeric intervals [LOW_RANGE, HIGH_RANGE] of the two rows intersect. */
  public static boolean rangesOverlap(Map<String, String> a, Map<String, String> b) {
    Optional<BigInteger> aLow = toNumber(a.get("LOW_RANGE"));
    Optional<BigInteger> aHigh = toNumber(a.get("HIGH_RANGE"));
    Optional<BigInteger> bLow = toNumber(b.get("LOW_RANGE"));
    Optional<BigInteger> bHigh = toNumber(b.get("HIGH_RANGE"));
    return aLow.isPresent()
        && aHigh.isPresent()
        && bLow.isPresent()
        && bHigh.isPresent()
        && aLow.get().compareTo(bHigh.get()) <= 0
        && bLow.get().compareTo(aHigh.get()) <= 0;
  }

  /**
   * Names of the ranges ({@code LOW_RANGE} / {@code HIGH_RANGE}) that are more precise than the
   * BIN.
   *
   * <p>AFM only knows the first {@code len(bin)} digits of a card and pads the rest with zeros, so
   * everything after that position must be padding: only {@code 0} in the low range, only {@code
   * 9} in the high one. Looking at that tail (and not at trailing zeros/nines of the whole value)
   * keeps valid the BINs that themselves end with 0 or 9.
   */
  public static List<String> columnsMorePreciseThanBin(String bin, String low, String high) {
    List<String> wrong = new ArrayList<>();
    if (!tail(low, bin.length()).replaceAll("^0+", "").isEmpty()) {
      wrong.add("LOW_RANGE");
    }
    if (!tail(high, bin.length()).replaceAll("^9+", "").isEmpty()) {
      wrong.add("HIGH_RANGE");
    }
    return wrong;
  }

  private static String tail(String value, int from) {
    return from >= value.length() ? "" : value.substring(from);
  }

  private static String padRight(String value, char padding) {
    StringBuilder padded = new StringBuilder(value);
    while (padded.length() < RANGE_LENGTH) {
      padded.append(padding);
    }
    return padded.toString();
  }
}
