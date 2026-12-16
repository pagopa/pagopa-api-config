package it.gov.pagopa.apiconfig.core.bintable.infra;

import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Configuration of the BIN table feature. Both values default to empty so the application starts
 * even where the secret is not provisioned yet: the endpoints then answer "not configured".
 */
@Component
public class BinTableProperties {

  private final String environment;
  private final String connectionString;

  public BinTableProperties(
      // helm sets ENV to dev/uat/prod; BIN_TABLE_ENVIRONMENT overrides it when set
      @Value("${bintable.environment:}") String environment,
      @Value("${bintable.storage.connection-string:}") String connectionString) {
    this.environment = environment;
    this.connectionString = connectionString == null ? "" : connectionString;
  }

  public Optional<BinTableEnvironment> environment() {
    return BinTableEnvironment.parse(environment);
  }

  /** A secret: never log it or put it in a response. */
  public String connectionString() {
    return connectionString;
  }

  public boolean isConfigured() {
    return environment().isPresent() && !connectionString.isBlank();
  }

  /** The {@code AccountName} of the connection string (shown in confirmations), never the key. */
  public String storageAccount() {
    for (String part : connectionString.split(";")) {
      int separator = part.indexOf('=');
      if (separator > 0
          && part.substring(0, separator).trim().equals("AccountName")
          && separator < part.length() - 1) {
        return part.substring(separator + 1).trim();
      }
    }
    return "unknown";
  }

  @Override
  public String toString() {
    return "BinTableProperties[environment=" + environment + ", configured=" + isConfigured() + "]";
  }
}
