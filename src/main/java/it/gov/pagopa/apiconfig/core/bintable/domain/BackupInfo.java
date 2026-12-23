package it.gov.pagopa.apiconfig.core.bintable.domain;

import java.time.Instant;

/**
 * Description of a stored backup, as listed to the user. Backups made by the CLI have no {@code
 * sourceFile}; {@code rowCount}, {@code sha256}, {@code createdBy} and {@code sourceTable} are
 * {@code null} when the blob has no such metadata (for instance a file uploaded by hand).
 *
 * @param operation text of the blob name, kept as is so unknown operations are listed too
 * @param label free text given when the backup was taken, {@code ""} if none
 * @param sourceFile name of the Excel (add) or CSV (migrate) the change started from, {@code ""} if none
 */
public record BackupInfo(
    String blobName,
    Instant createdUtc,
    String operation,
    String label,
    String sourceFile,
    Integer rowCount,
    String sha256,
    String createdBy,
    String sourceTable) {}
