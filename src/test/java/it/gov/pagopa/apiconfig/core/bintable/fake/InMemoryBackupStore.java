package it.gov.pagopa.apiconfig.core.bintable.fake;

import it.gov.pagopa.apiconfig.core.bintable.domain.BackupFormat;
import it.gov.pagopa.apiconfig.core.bintable.domain.BackupInfo;
import it.gov.pagopa.apiconfig.core.bintable.port.BackupStore;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/** Backup container of the tests: refuses to overwrite a blob, like the real upload does. */
public class InMemoryBackupStore implements BackupStore {

  /** Shared with {@link InMemoryBinTableStore}. */
  public final List<String> events;

  public final Map<String, byte[]> blobs = new LinkedHashMap<>();
  public final Map<String, Map<String, String>> metadata = new LinkedHashMap<>();

  private boolean failNextUpload;

  public InMemoryBackupStore() {
    this(new ArrayList<>());
  }

  public InMemoryBackupStore(List<String> events) {
    this.events = events;
  }

  public void failNextUpload() {
    failNextUpload = true;
  }

  @Override
  public void upload(String blobName, byte[] data, Map<String, String> meta) {
    if (failNextUpload) {
      failNextUpload = false;
      throw new IllegalStateException("simulated upload failure");
    }
    if (blobs.containsKey(blobName)) {
      throw new IllegalStateException("blob exists");
    }
    events.add("backup " + blobName);
    blobs.put(blobName, data);
    metadata.put(blobName, new LinkedHashMap<>(meta));
  }

  @Override
  public List<BackupInfo> list(String tablePrefix) {
    List<BackupInfo> result = new ArrayList<>();
    blobs.keySet().stream()
        .filter(name -> name.startsWith(tablePrefix))
        .filter(name -> BackupFormat.parseBlobName(name).isPresent())
        .forEach(name -> result.add(BackupFormat.info(name, metadata.get(name))));
    return result;
  }

  @Override
  public byte[] download(String blobName) {
    byte[] data = blobs.get(blobName);
    if (data == null) {
      throw new NoSuchElementException(blobName);
    }
    return data;
  }

  @Override
  public void delete(String blobName) {
    if (blobs.remove(blobName) == null) {
      throw new NoSuchElementException(blobName);
    }
    metadata.remove(blobName);
  }
}
