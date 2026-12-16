package it.gov.pagopa.apiconfig.core.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import it.gov.pagopa.apiconfig.ApiConfig;
import it.gov.pagopa.apiconfig.core.exception.AppError;
import it.gov.pagopa.apiconfig.core.exception.AppException;
import it.gov.pagopa.apiconfig.core.model.bintable.ApplyResult;
import it.gov.pagopa.apiconfig.core.model.bintable.BackupDto;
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
}
