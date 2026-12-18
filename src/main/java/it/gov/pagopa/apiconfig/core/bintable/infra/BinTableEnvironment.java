package it.gov.pagopa.apiconfig.core.bintable.infra;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * The environment this API-Config instance serves. It is decided by the deployment, never by the
 * caller, and it fixes the table name (same mapping as {@code binmgr/config.py}).
 */
public enum BinTableEnvironment {
  DEV("pagopadweuafmsaissuerrangetable"),
  UAT("pagopauweuafmsaissuerrangetable"),
  PROD("pagopapweuafmsaissuerrangetable");

  private final String tableName;

  BinTableEnvironment(String tableName) {
    this.tableName = tableName;
  }

  public String tableName() {
    return tableName;
  }

  /** Case-insensitive; anything that is not DEV, UAT or PROD (e.g. "azure", blank) is empty. */
  public static Optional<BinTableEnvironment> parse(String value) {
    if (value == null) {
      return Optional.empty();
    }
    String normalized = value.trim().toUpperCase(Locale.ROOT);
    return Arrays.stream(values()).filter(e -> e.name().equals(normalized)).findFirst();
  }
}
