package it.gov.pagopa.apiconfig.core.bintable.port;

import java.util.Map;

/**
 * A row as read from the table, with the ETag Azure gave it. A write that carries the ETag fails
 * if somebody changed the row in the meantime.
 */
public record StoredRow(Map<String, String> values, String etag) {}
