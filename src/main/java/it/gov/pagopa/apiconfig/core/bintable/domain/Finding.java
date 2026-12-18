package it.gov.pagopa.apiconfig.core.bintable.domain;

/**
 * A validation or report message produced by a plan.
 *
 * @param level error (blocking), warning or info
 * @param row spreadsheet line the message refers to (header = line 1), or {@code null} when the
 *     message is not tied to a single input row
 * @param message human readable text (English, free form: tests compare codes and rows only)
 * @param code identifier of the check, see {@link Checks}; {@code null} for runtime messages
 */
public record Finding(Level level, Integer row, String message, String code) {

  public enum Level {
    ERROR,
    WARNING,
    INFO
  }

  public boolean isError() {
    return level == Level.ERROR;
  }
}
