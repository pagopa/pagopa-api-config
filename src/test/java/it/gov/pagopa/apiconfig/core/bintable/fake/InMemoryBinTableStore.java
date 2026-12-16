package it.gov.pagopa.apiconfig.core.bintable.fake;

import it.gov.pagopa.apiconfig.core.bintable.domain.Rows;
import it.gov.pagopa.apiconfig.core.bintable.port.BinTableStore;
import it.gov.pagopa.apiconfig.core.bintable.port.StoredRow;
import it.gov.pagopa.apiconfig.core.bintable.port.TableOperation;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Table of the tests: same rules as Azure for batches (one partition, at most 100 operations,
 * all-or-nothing) and for ETags (a version counter per row).
 */
public class InMemoryBinTableStore implements BinTableStore {

  /** Shared with {@link InMemoryBackupStore} so tests can check "backup first, then writes". */
  public final List<String> events;

  /** Number of batches run so far. */
  public int chunks;

  private final Map<List<String>, Map<String, String>> rows = new TreeMap<>(keyOrder());
  private final Map<List<String>, Integer> versions = new LinkedHashMap<>();
  private final Set<String> failingPartitions = new HashSet<>();
  private int versionCounter;

  public InMemoryBinTableStore() {
    this(new ArrayList<>());
  }

  public InMemoryBinTableStore(List<String> events) {
    this.events = events;
  }

  private static java.util.Comparator<List<String>> keyOrder() {
    return (a, b) -> {
      int byPartition = Rows.compareCodePoints(a.get(0), b.get(0));
      return byPartition != 0 ? byPartition : Rows.compareCodePoints(a.get(1), b.get(1));
    };
  }

  /** Test setup: puts rows in the table without logging an event. */
  public InMemoryBinTableStore with(List<Map<String, String>> initial) {
    initial.forEach(row -> put(row));
    return this;
  }

  /** Makes every chunk of this partition fail. */
  public void failOn(String partitionKey) {
    failingPartitions.add(partitionKey);
  }

  public void stopFailing() {
    failingPartitions.clear();
  }

  /** The rows as the tests compare them. */
  public List<Map<String, String>> rows() {
    return new ArrayList<>(rows.values());
  }

  @Override
  public List<StoredRow> readStoredRows() {
    List<StoredRow> result = new ArrayList<>();
    rows.forEach(
        (key, values) ->
            result.add(new StoredRow(new LinkedHashMap<>(values), String.valueOf(versions.get(key)))));
    return result;
  }

  @Override
  public List<OperationResult> apply(List<TableOperation> operations) {
    OperationResult[] results = new OperationResult[operations.size()];
    // Group by partition keeping the order inside it, then cut chunks of 100.
    Map<String, List<Integer>> byPartition = new LinkedHashMap<>();
    for (int i = 0; i < operations.size(); i++) {
      byPartition.computeIfAbsent(operations.get(i).partitionKey(), k -> new ArrayList<>()).add(i);
    }
    for (List<Integer> indexes : byPartition.values()) {
      for (int from = 0; from < indexes.size(); from += 100) {
        runChunk(operations, indexes.subList(from, Math.min(from + 100, indexes.size())), results);
      }
    }
    return List.of(results);
  }

  private void runChunk(List<TableOperation> operations, List<Integer> chunk, OperationResult[] results) {
    chunks++;
    String error = null;
    if (failingPartitions.contains(operations.get(chunk.get(0)).partitionKey())) {
      error = "simulated failure";
    } else {
      // Dry run on a copy: the chunk is all-or-nothing.
      Map<List<String>, Map<String, String>> copy = new TreeMap<>(keyOrder());
      copy.putAll(rows);
      Map<List<String>, Integer> copyVersions = new LinkedHashMap<>(versions);
      for (int index : chunk) {
        error = check(operations.get(index), copy, copyVersions);
        if (error != null) {
          break;
        }
      }
    }
    for (int index : chunk) {
      TableOperation operation = operations.get(index);
      boolean ok = error == null;
      if (ok) {
        execute(operation);
      }
      results[index] = new OperationResult(operation, ok, error);
    }
  }

  private String check(
      TableOperation operation, Map<List<String>, Map<String, String>> state, Map<List<String>, Integer> stateVersions) {
    List<String> key = List.of(operation.partitionKey(), operation.rowKey());
    boolean exists = state.containsKey(key);
    if (operation instanceof TableOperation.Insert) {
      if (exists) {
        return "entity already exists";
      }
      state.put(key, Map.of());
      return null;
    }
    if (operation instanceof TableOperation.Upsert) {
      state.put(key, Map.of());
      return null;
    }
    String etag = operation instanceof TableOperation.Replace r ? r.etag()
        : operation instanceof TableOperation.Merge m ? m.etag()
        : ((TableOperation.Delete) operation).etag();
    if (!exists) {
      return "entity not found";
    }
    if (!String.valueOf(stateVersions.get(key)).equals(etag)) {
      return "etag does not match";
    }
    if (operation instanceof TableOperation.Delete) {
      state.remove(key);
    }
    return null;
  }

  private void execute(TableOperation operation) {
    events.add("write " + operation.getClass().getSimpleName() + " " + operation.partitionKey() + "/" + operation.rowKey());
    if (operation instanceof TableOperation.Insert i) {
      put(i.entity());
    } else if (operation instanceof TableOperation.Upsert u) {
      put(u.entity());
    } else if (operation instanceof TableOperation.Replace r) {
      put(r.entity());
    } else if (operation instanceof TableOperation.Merge m) {
      List<String> key = List.of(m.partitionKey(), m.rowKey());
      Map<String, String> merged = new LinkedHashMap<>(rows.get(key));
      merged.putAll(m.properties());
      put(merged);
    } else if (operation instanceof TableOperation.Delete d) {
      List<String> key = List.of(d.partitionKey(), d.rowKey());
      rows.remove(key);
      versions.remove(key);
    }
  }

  private void put(Map<String, String> entity) {
    List<String> key = List.of(entity.get("PartitionKey"), entity.get("RowKey"));
    rows.put(key, new LinkedHashMap<>(entity));
    versions.put(key, ++versionCounter);
  }
}
