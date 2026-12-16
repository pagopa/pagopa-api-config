package it.gov.pagopa.apiconfig.core.bintable.domain;

/** An input cannot be used at all; {@code code} is the blocking check of {@link Checks} that failed. */
public class CheckFailedException extends RuntimeException {

  private final String code;

  public CheckFailedException(String code, String message) {
    super(message);
    this.code = code;
  }

  public String getCode() {
    return code;
  }
}
