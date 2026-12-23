package it.gov.pagopa.apiconfig.core.bintable.port;

import java.util.List;
import java.util.Map;

/**
 * Read-only access to the BIN table. Phase 1 deliberately has no write method: the only thing the
 * application can do with the table is to read it.
 */
public interface BinTableReader {

  /**
   * Reads the whole table, sorted by (PartitionKey, RowKey). Values are plain strings; system
   * properties and null values are dropped, but missing schema columns are NOT filled in, so a
   * row that lacks a property stays visibly incomplete. PartitionKey and RowKey are always
   * present ({@code ""} if empty).
   */
  List<Map<String, String>> readSnapshot();
}
