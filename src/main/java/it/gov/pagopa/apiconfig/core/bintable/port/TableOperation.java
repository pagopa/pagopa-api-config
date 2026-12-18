package it.gov.pagopa.apiconfig.core.bintable.port;

import java.util.Map;

/** One write on the BIN table. Entities are plain strings: no operation ever writes a null. */
public sealed interface TableOperation {

  /** Rows are grouped by this key: Azure runs a batch only inside one partition. */
  String partitionKey();

  String rowKey();

  /** Creates a row; fails if the key already exists. */
  record Insert(Map<String, String> entity) implements TableOperation {
    @Override
    public String partitionKey() {
      return entity.get("PartitionKey");
    }

    @Override
    public String rowKey() {
      return entity.get("RowKey");
    }
  }

  /** Replaces the whole row (properties missing from the entity disappear); fails on a stale ETag. */
  record Replace(Map<String, String> entity, String etag) implements TableOperation {
    @Override
    public String partitionKey() {
      return entity.get("PartitionKey");
    }

    @Override
    public String rowKey() {
      return entity.get("RowKey");
    }
  }

  /** Changes only the given properties, the others are kept; fails on a stale ETag. */
  record Merge(String partitionKey, String rowKey, Map<String, String> properties, String etag)
      implements TableOperation {}

  /** Deletes the row; fails on a stale ETag. */
  record Delete(String partitionKey, String rowKey, String etag) implements TableOperation {}

  /** Insert or replace, without an ETag (used by restore, which has checked the whole table). */
  record Upsert(Map<String, String> entity) implements TableOperation {
    @Override
    public String partitionKey() {
      return entity.get("PartitionKey");
    }

    @Override
    public String rowKey() {
      return entity.get("RowKey");
    }
  }
}
