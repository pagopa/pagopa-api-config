package it.gov.pagopa.apiconfig.core.bintable.infra;

import com.microsoft.azure.storage.AccessCondition;
import com.microsoft.azure.storage.CloudStorageAccount;
import com.microsoft.azure.storage.StorageException;
import com.microsoft.azure.storage.blob.BlobListingDetails;
import com.microsoft.azure.storage.blob.CloudBlob;
import com.microsoft.azure.storage.blob.CloudBlobContainer;
import com.microsoft.azure.storage.blob.CloudBlockBlob;
import com.microsoft.azure.storage.blob.ListBlobItem;
import it.gov.pagopa.apiconfig.core.bintable.domain.BackupFormat;
import it.gov.pagopa.apiconfig.core.bintable.domain.BackupInfo;
import it.gov.pagopa.apiconfig.core.bintable.port.BackupStore;
import it.gov.pagopa.apiconfig.core.exception.AppError;
import it.gov.pagopa.apiconfig.core.exception.AppException;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Backups of the BIN table in the blob container of the same storage account. The container is
 * created by Terraform: this class never creates it, a missing container is an error.
 */
@Slf4j
@Component
public class AzureBackupStore implements BackupStore {

  private static final int HTTP_NOT_FOUND = 404;
  private static final int HTTP_CONFLICT = 409;
  private static final int HTTP_PRECONDITION_FAILED = 412;

  private final BinTableProperties properties;

  public AzureBackupStore(BinTableProperties properties) {
    this.properties = properties;
  }

  @Override
  public void upload(String blobName, byte[] data, Map<String, String> metadata) {
    CloudBlobContainer container = container();
    try {
      if (!container.exists()) {
        throw new IllegalStateException("The backup container does not exist");
      }
      CloudBlockBlob blob = container.getBlockBlobReference(blobName);
      blob.setMetadata(new HashMap<>(metadata));
      // "If-None-Match: *": a backup is never overwritten.
      blob.uploadFromByteArray(data, 0, data.length, AccessCondition.generateIfNotExistsCondition(), null, null);
    } catch (StorageException e) {
      if (e.getHttpStatusCode() == HTTP_CONFLICT || e.getHttpStatusCode() == HTTP_PRECONDITION_FAILED) {
        throw new IllegalStateException("The backup blob already exists");
      }
      throw new IllegalStateException("Backup upload failed: HTTP " + e.getHttpStatusCode());
    } catch (IllegalStateException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("Backup upload failed: " + e.getClass().getSimpleName());
    }
  }

  @Override
  public List<BackupInfo> list(String tablePrefix) {
    try {
      List<BackupInfo> backups = new ArrayList<>();
      for (ListBlobItem item :
          container().listBlobs(tablePrefix, true, EnumSet.of(BlobListingDetails.METADATA), null, null)) {
        if (item instanceof CloudBlob blob && BackupFormat.parseBlobName(blob.getName()).isPresent()) {
          backups.add(BackupFormat.info(blob.getName(), blob.getMetadata()));
        }
      }
      return backups;
    } catch (Exception e) {
      log.error("Cannot list the BIN table backups: {}", e.getClass().getSimpleName());
      throw new AppException(AppError.AZURE_STORAGE_ERROR);
    }
  }

  @Override
  public byte[] download(String blobName) {
    try {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      container().getBlockBlobReference(blobName).download(out);
      return out.toByteArray();
    } catch (StorageException e) {
      if (e.getHttpStatusCode() == HTTP_NOT_FOUND) {
        throw new NoSuchElementException(blobName);
      }
      log.error("Cannot download a BIN table backup: HTTP {}", e.getHttpStatusCode());
      throw new AppException(AppError.AZURE_STORAGE_ERROR);
    } catch (AppException e) {
      throw e;
    } catch (Exception e) {
      log.error("Cannot download a BIN table backup: {}", e.getClass().getSimpleName());
      throw new AppException(AppError.AZURE_STORAGE_ERROR);
    }
  }

  @Override
  public void delete(String blobName) {
    try {
      container().getBlockBlobReference(blobName).delete();
    } catch (StorageException e) {
      if (e.getHttpStatusCode() == HTTP_NOT_FOUND) {
        throw new NoSuchElementException(blobName);
      }
      log.error("Cannot delete a BIN table backup: HTTP {}", e.getHttpStatusCode());
      throw new AppException(AppError.AZURE_STORAGE_ERROR);
    } catch (AppException e) {
      throw e;
    } catch (Exception e) {
      log.error("Cannot delete a BIN table backup: {}", e.getClass().getSimpleName());
      throw new AppException(AppError.AZURE_STORAGE_ERROR);
    }
  }

  private CloudBlobContainer container() {
    if (!properties.isConfigured()) {
      throw new AppException(AppError.BIN_TABLE_NOT_CONFIGURED);
    }
    try {
      return CloudStorageAccount.parse(properties.connectionString())
          .createCloudBlobClient()
          .getContainerReference(properties.backupContainer());
    } catch (Exception e) {
      log.error("Cannot open the BIN table backup container: {}", e.getClass().getSimpleName());
      throw new AppException(AppError.AZURE_STORAGE_ERROR);
    }
  }
}
