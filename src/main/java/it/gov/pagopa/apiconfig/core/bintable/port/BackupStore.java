package it.gov.pagopa.apiconfig.core.bintable.port;

import it.gov.pagopa.apiconfig.core.bintable.domain.BackupInfo;
import java.util.List;
import java.util.Map;

/**
 * The container with the backups of the BIN table. It must already exist (Terraform creates it):
 * the application never creates it.
 */
public interface BackupStore {

  /**
   * @throws IllegalStateException if the blob already exists or the container is missing: a backup
   *     is never overwritten
   */
  void upload(String blobName, byte[] data, Map<String, String> metadata);

  /** Backups whose blob name starts with {@code tablePrefix}, blobs that are not backups ignored. */
  List<BackupInfo> list(String tablePrefix);

  /** @throws java.util.NoSuchElementException if there is no such blob */
  byte[] download(String blobName);

  /** @throws java.util.NoSuchElementException if there is no such blob */
  void delete(String blobName);
}
