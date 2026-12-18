package it.gov.pagopa.apiconfig.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.gov.pagopa.apiconfig.core.bintable.domain.BackupOperation;
import it.gov.pagopa.apiconfig.core.bintable.fake.InMemoryBackupStore;
import it.gov.pagopa.apiconfig.core.bintable.fake.InMemoryBinTableStore;
import it.gov.pagopa.apiconfig.core.bintable.infra.BinTableProperties;
import it.gov.pagopa.apiconfig.core.exception.AppException;
import it.gov.pagopa.apiconfig.core.model.bintable.BackupDto;
import it.gov.pagopa.apiconfig.core.model.bintable.BackupList;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class BinTableWriteServiceBackupTest {

  private static final Instant NOW = Instant.parse("2026-12-09T10:14:51Z");

  private InMemoryBackupStore backups;
  private InMemoryBinTableStore table;
  private BinTableProperties properties;
  private BinTableWriteService service;

  private BinTableBackupService backupServiceAt(Instant now) {
    return new BinTableBackupService(properties, table, backups, Clock.fixed(now, ZoneOffset.UTC));
  }

  @BeforeEach
  void setUp() {
    properties = new BinTableProperties("uat", "AccountName=pagopauafm;AccountKey=NOT-A-REAL-KEY");
    table =
        new InMemoryBinTableStore()
            .with(List.of(Map.of("PartitionKey", "402360", "RowKey", "402360", "ABI", "07601")));
    backups = new InMemoryBackupStore();
    BinTableBackupService backupService = backupServiceAt(NOW);
    service =
        new BinTableWriteService(
            new BinTableService(properties, table), table, new ApplyRunner(table, backupService), backupService);
  }

  @Test
  void aManualBackupHasNoSourceFileAndKeepsItsLabel() {
    BackupDto backup = service.createManualBackup("before the meeting");

    assertEquals("manual", backup.getOperation());
    assertEquals("before the meeting", backup.getLabel());
    assertEquals("", backup.getSourceFile());
    assertEquals(1, backup.getRowCount());
    assertTrue(backups.blobs.containsKey(backup.getBlobName()));
  }

  @Test
  void listParsesADateOnlyToAsTheWholeDay() {
    backupServiceAt(Instant.parse("2026-12-09T23:59:59Z")).create(BackupOperation.MANUAL, "", "");
    backupServiceAt(Instant.parse("2026-12-10T00:00:00Z")).create(BackupOperation.MANUAL, "", "");

    BackupList list = service.listBackups("2026-12-09", "2026-12-09", 0, 50);

    assertEquals(1, list.getBackups().size());
    assertEquals("2026-12-09T23:59:59Z", list.getBackups().get(0).getCreatedUtc());
  }

  @Test
  void aTimeWithoutAZoneMeansUtcAndAnOffsetIsHonoured() {
    backupServiceAt(Instant.parse("2026-12-09T09:00:00Z")).create(BackupOperation.ADD, "", "");

    // 10:30 UTC is after the backup; 10:30+02:00 is 08:30 UTC, before it
    assertEquals(1, service.listBackups(null, "2026-12-09T10:30", 0, 50).getBackups().size());
    assertEquals(0, service.listBackups(null, "2026-12-09T10:30:00+02:00", 0, 50).getBackups().size());
  }

  @Test
  void aBackupOfTheCliShowsAnEmptySourceFile() {
    backups.upload(
        "pagopauweuafmsaissuerrangetable/20261201T080000Z_add.csv",
        "PartitionKey,RowKey\n".getBytes(),
        Map.of("operation", "add"));

    assertEquals("", service.listBackups(null, null, 0, 50).getBackups().get(0).getSourceFile());
  }

  @Test
  void anInvalidDateIs400() {
    AppException error = assertThrows(AppException.class, () -> service.listBackups("yesterday", null, 0, 50));

    assertEquals(HttpStatus.BAD_REQUEST, error.getHttpStatus());
  }

  // ---- pages and delete ---------------------------------------------------------------------

  /** Five backups, one per day from 2026-12-01 to 2026-12-05. */
  private void fiveBackups() {
    for (int day = 1; day <= 5; day++) {
      backupServiceAt(Instant.parse("2026-12-0" + day + "T08:00:00Z")).create(BackupOperation.MANUAL, "day " + day, "");
    }
  }

  @Test
  void backupsComeNewestFirstInPages() {
    fiveBackups();

    BackupList first = service.listBackups(null, null, 0, 2);
    BackupList last = service.listBackups(null, null, 2, 2);

    assertEquals(List.of("day 5", "day 4"), first.getBackups().stream().map(BackupDto::getLabel).toList());
    assertEquals(List.of("day 1"), last.getBackups().stream().map(BackupDto::getLabel).toList());
    assertEquals(0, first.getPageInfo().getPage());
    assertEquals(2, first.getPageInfo().getLimit());
    assertEquals(2, first.getPageInfo().getItemsFound());
    assertEquals(5, first.getPageInfo().getTotalItems());
    assertEquals(3, first.getPageInfo().getTotalPages());
    assertEquals(1, last.getPageInfo().getItemsFound());
  }

  @Test
  void aHugeLimitDoesNotOverflowThePagination() {
    fiveBackups();

    BackupList first = service.listBackups(null, null, 0, Integer.MAX_VALUE);
    BackupList second = service.listBackups(null, null, 1, Integer.MAX_VALUE);

    assertEquals(5, first.getBackups().size());
    assertEquals(1, first.getPageInfo().getTotalPages());
    assertEquals(0, second.getBackups().size()); // beyond the end, not a 500
    assertEquals(1, second.getPageInfo().getTotalPages());
  }

  @Test
  void pagesAreCutAfterTheDateFilter() {
    fiveBackups();

    BackupList list = service.listBackups("2026-12-02", "2026-12-04", 0, 2);

    assertEquals(3, list.getPageInfo().getTotalItems());
    assertEquals(List.of("day 4", "day 3"), list.getBackups().stream().map(BackupDto::getLabel).toList());
  }

  @Test
  void aPageBeyondTheEndIsEmptyButKeepsTheTotals() {
    fiveBackups();

    BackupList list = service.listBackups(null, null, 9, 2);

    assertTrue(list.getBackups().isEmpty());
    assertEquals(0, list.getPageInfo().getItemsFound());
    assertEquals(5, list.getPageInfo().getTotalItems());
  }

  @Test
  void noBackupsIsOneEmptyListWithNoPages() {
    BackupList list = service.listBackups(null, null, 0, 20);

    assertTrue(list.getBackups().isEmpty());
    assertEquals(0, list.getPageInfo().getTotalItems());
    assertEquals(0, list.getPageInfo().getTotalPages());
  }

  @Test
  void deletingABackupRemovesItFromTheList() {
    fiveBackups();
    String name = service.listBackups(null, null, 0, 1).getBackups().get(0).getBlobName();

    service.deleteBackup(name.substring(name.indexOf('/') + 1));

    assertEquals(4, service.listBackups(null, null, 0, 50).getPageInfo().getTotalItems());
    assertTrue(!backups.blobs.containsKey(name));
  }
}
