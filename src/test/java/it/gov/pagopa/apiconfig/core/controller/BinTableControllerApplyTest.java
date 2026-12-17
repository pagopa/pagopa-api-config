package it.gov.pagopa.apiconfig.core.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import it.gov.pagopa.apiconfig.ApiConfig;
import it.gov.pagopa.apiconfig.core.exception.AppError;
import it.gov.pagopa.apiconfig.core.exception.AppException;
import it.gov.pagopa.apiconfig.core.model.PageInfo;
import it.gov.pagopa.apiconfig.core.model.bintable.ApplyResult;
import it.gov.pagopa.apiconfig.core.model.bintable.BackupDto;
import it.gov.pagopa.apiconfig.core.model.bintable.BackupList;
import it.gov.pagopa.apiconfig.core.model.bintable.ChangeSetAnalysis;
import it.gov.pagopa.apiconfig.core.model.bintable.MigrateAnalysis;
import it.gov.pagopa.apiconfig.core.model.bintable.RestoreAnalysis;
import it.gov.pagopa.apiconfig.core.service.BinTableWriteService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

/** The write endpoints of the BIN table; the service is mocked, its rules are tested apart. */
@SpringBootTest(classes = ApiConfig.class)
@AutoConfigureMockMvc
class BinTableControllerApplyTest {

  @Autowired private MockMvc mvc;

  @MockBean private BinTableWriteService writeService;

  private static MockMultipartFile file() {
    return new MockMultipartFile("file", "psp.xlsx", "application/octet-stream", new byte[] {1});
  }

  private static ApplyResult completed() {
    return ApplyResult.builder()
        .applied(true)
        .completed(true)
        .verified(true)
        .written(2)
        .failures(List.of())
        .warnings(List.of())
        .backup(
            BackupDto.builder()
                .blobName("t/20261209T101451Z_add.csv")
                .operation("add")
                .label("")
                .sourceFile("psp.xlsx")
                .build())
        .build();
  }

  @Test
  void postAddApplyReturnsTheResult() throws Exception {
    when(writeService.applyAdd(any(), eq(true), eq("abc"), eq("new PSP"))).thenReturn(completed());

    mvc.perform(
            multipart("/bin-table/add/apply")
                .file(file())
                .param("update", "true")
                .param("fingerprint", "abc")
                .param("label", "new PSP"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.completed").value(true))
        .andExpect(jsonPath("$.written").value(2))
        .andExpect(jsonPath("$.backup.blob_name").value("t/20261209T101451Z_add.csv"))
        .andExpect(jsonPath("$.backup.source_file").value("psp.xlsx"));
  }

  @Test
  void postAddApplyWithoutAFingerprintIs400() throws Exception {
    mvc.perform(multipart("/bin-table/add/apply").file(file())).andExpect(status().isBadRequest());
    mvc.perform(multipart("/bin-table/add/apply").file(file()).param("fingerprint", " "))
        .andExpect(status().isBadRequest());
  }

  @Test
  void postAddApplyWhenTheTableChangedIs409() throws Exception {
    when(writeService.applyAdd(any(), anyBoolean(), any(), any()))
        .thenThrow(new AppException(AppError.BIN_TABLE_CHANGED));

    mvc.perform(multipart("/bin-table/add/apply").file(file()).param("fingerprint", "abc"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.title").value("BIN table changed"));
  }

  @Test
  void postBackupsCreatesAManualBackup() throws Exception {
    when(writeService.createManualBackup("before"))
        .thenReturn(BackupDto.builder().blobName("t/20261209T101451Z_manual.csv").operation("manual").label("before").sourceFile("").build());

    mvc.perform(post("/bin-table/backups").contentType("application/json").content("{\"label\":\"before\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.operation").value("manual"))
        .andExpect(jsonPath("$.label").value("before"));
  }

  @Test
  void postBackupsWithoutABodyIsAllowed() throws Exception {
    when(writeService.createManualBackup(null))
        .thenReturn(BackupDto.builder().blobName("t/20261209T101451Z_manual.csv").operation("manual").build());

    mvc.perform(post("/bin-table/backups")).andExpect(status().isOk());
  }

  @Test
  void getBackupsReturnsTheSourceFileOfTheAddBackups() throws Exception {
    when(writeService.listBackups("2026-12-01", null, 0, 50))
        .thenReturn(
            BackupList.builder()
                .backups(List.of(BackupDto.builder().blobName("t/20261209T101451Z_add.csv").operation("add").sourceFile("psp.xlsx").label("").build()))
                .build());

    mvc.perform(get("/bin-table/backups").param("from", "2026-12-01"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.backups[0].source_file").value("psp.xlsx"));
  }

  @Test
  void postMigrateAnalyzeReturnsThePlan() throws Exception {
    when(writeService.analyzeMigrate(any()))
        .thenReturn(
            MigrateAnalysis.builder()
                .fingerprint("abc")
                .accepted(true)
                .updates(List.of(new MigrateAnalysis.MigrateUpdate("402360", "402360", "402360", "07601", "08000", 2)))
                .notFound(List.of())
                .abiMismatches(List.of())
                .multiRow(List.of())
                .rangeEvents(List.of())
                .errors(List.of())
                .warnings(List.of())
                .summaryByCode(java.util.Map.of())
                .build());

    mvc.perform(multipart("/bin-table/migrate/analyze").file(file()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accepted").value(true))
        .andExpect(jsonPath("$.updates[0].abi_to").value("08000"));
    mvc.perform(multipart("/bin-table/migrate/analyze")).andExpect(status().isBadRequest());
  }

  @Test
  void postMigrateApplyReturnsTheResult() throws Exception {
    when(writeService.applyMigrate(any(), eq("abc"), eq(null))).thenReturn(completed());

    mvc.perform(multipart("/bin-table/migrate/apply").file(file()).param("fingerprint", "abc"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.completed").value(true));
    mvc.perform(multipart("/bin-table/migrate/apply").file(file())).andExpect(status().isBadRequest());
  }

  @Test
  void postRestoreAnalyzeReturnsTheCountsAndRequiresABackupName() throws Exception {
    when(writeService.analyzeRestore("20261209T101451Z_add.csv"))
        .thenReturn(
            RestoreAnalysis.builder()
                .fingerprint("abc")
                .accepted(true)
                .toInsert(List.of())
                .toReplace(List.of(java.util.Map.of("PartitionKey", "402360")))
                .toDelete(List.of())
                .unchanged(7)
                .errors(List.of())
                .warnings(List.of())
                .note(RestoreAnalysis.NOTE)
                .build());

    mvc.perform(post("/bin-table/restore/analyze").contentType("application/json").content("{\"backup_name\":\"20261209T101451Z_add.csv\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.unchanged").value(7))
        .andExpect(jsonPath("$.to_replace[0].PartitionKey").value("402360"));
    mvc.perform(post("/bin-table/restore/analyze").contentType("application/json").content("{}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void postRestoreApplyReturnsTheResultAndRequiresTheFingerprint() throws Exception {
    when(writeService.applyRestore("x.csv", "abc", "undo")).thenReturn(completed());

    mvc.perform(post("/bin-table/restore/apply").contentType("application/json").content("{\"backup_name\":\"x.csv\",\"fingerprint\":\"abc\",\"label\":\"undo\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.completed").value(true));
    mvc.perform(post("/bin-table/restore/apply").contentType("application/json").content("{\"backup_name\":\"x.csv\"}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void postChangesAnalyzeParsesTheOperationsAndReturnsTheAnalysis() throws Exception {
    when(writeService.analyzeChanges(any()))
        .thenReturn(ChangeSetAnalysis.builder().fingerprint("abc").accepted(true).changes(List.of()).overlaps(List.of())
            .errors(List.of()).warnings(List.of()).summaryByCode(java.util.Map.of()).build());

    mvc.perform(
            post("/bin-table/changes/analyze")
                .contentType("application/json")
                .content("{\"operations\":[{\"kind\":\"update\",\"partition_key\":\"402360\",\"row_key\":\"402360\",\"values\":{\"CIRCUIT\":\"MASTERCARD\"}}]}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accepted").value(true));
    mvc.perform(post("/bin-table/changes/analyze").contentType("application/json").content("{}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void postChangesApplyReturnsTheResultAndRequiresTheFingerprint() throws Exception {
    when(writeService.applyChanges(any(), eq("abc"), eq("fix"))).thenReturn(completed());

    mvc.perform(
            post("/bin-table/changes/apply")
                .contentType("application/json")
                .content("{\"operations\":[{\"kind\":\"delete\",\"partition_key\":\"1\",\"row_key\":\"1\"}],\"fingerprint\":\"abc\",\"label\":\"fix\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.completed").value(true));
    mvc.perform(
            post("/bin-table/changes/apply")
                .contentType("application/json")
                .content("{\"operations\":[]}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void getBackupsPassesPageAndLimitAndReturnsPageInfo() throws Exception {
    when(writeService.listBackups(null, null, 2, 20))
        .thenReturn(
            BackupList.builder()
                .backups(List.of())
                .pageInfo(PageInfo.builder().page(2).limit(20).itemsFound(0).totalItems(45L).totalPages(3).build())
                .build());

    mvc.perform(get("/bin-table/backups").param("page", "2").param("limit", "20"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.page_info.page").value(2))
        .andExpect(jsonPath("$.page_info.total_items").value(45))
        .andExpect(jsonPath("$.page_info.total_pages").value(3));
  }

  @Test
  void getBackupsRejectsANegativePageOrAZeroLimit() throws Exception {
    mvc.perform(get("/bin-table/backups").param("page", "-1")).andExpect(status().isBadRequest());
    mvc.perform(get("/bin-table/backups").param("limit", "0")).andExpect(status().isBadRequest());
  }

  @Test
  void deleteBackupAnswers204AndPassesTheNameWithItsExtension() throws Exception {
    mvc.perform(delete("/bin-table/backups/20261209T101451Z_add.csv")).andExpect(status().isNoContent());

    verify(writeService).deleteBackup("20261209T101451Z_add.csv");
  }
}
