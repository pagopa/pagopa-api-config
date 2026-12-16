package it.gov.pagopa.apiconfig.core.controller;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import it.gov.pagopa.apiconfig.ApiConfig;
import it.gov.pagopa.apiconfig.core.exception.AppError;
import it.gov.pagopa.apiconfig.core.exception.AppException;
import it.gov.pagopa.apiconfig.core.model.PageInfo;
import it.gov.pagopa.apiconfig.core.model.bintable.AddAnalysis;
import it.gov.pagopa.apiconfig.core.model.bintable.BinTableInfo;
import it.gov.pagopa.apiconfig.core.model.bintable.BinTableRows;
import it.gov.pagopa.apiconfig.core.service.BinTableService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(classes = ApiConfig.class)
@AutoConfigureMockMvc
class BinTableControllerTest {

  @Autowired private MockMvc mvc;

  @MockBean private BinTableService service;

  private static BinTableInfo info() {
    return BinTableInfo.builder()
        .environment("UAT")
        .tableName("pagopauweuafmsaissuerrangetable")
        .storageAccount("pagopauafm")
        .build();
  }

  @Test
  void infoReturnsEnvironmentTableAndAccount() throws Exception {
    when(service.info()).thenReturn(info());

    mvc.perform(get("/bin-table/info"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.environment").value("UAT"))
        .andExpect(jsonPath("$.table_name").value("pagopauweuafmsaissuerrangetable"))
        .andExpect(jsonPath("$.storage_account").value("pagopauafm"))
        .andExpect(content().string(not(containsString("AccountKey"))));
  }

  @Test
  void notConfiguredAnswers503WithAProblemJson() throws Exception {
    when(service.info()).thenThrow(new AppException(AppError.BIN_TABLE_NOT_CONFIGURED));

    mvc.perform(get("/bin-table/info"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.title").value("BIN table not configured"));
  }

  @Test
  void rowsPassFiltersAndPaginationToTheService() throws Exception {
    BinTableRows rows =
        BinTableRows.builder()
            .rows(List.of(Map.of("PartitionKey", "402360", "RowKey", "402360", "LOW_RANGE", "4023600000000000000")))
            .pageInfo(PageInfo.builder().page(0).limit(50).itemsFound(1).totalItems(1L).totalPages(1).build())
            .build();
    when(service.rows(eq("4023"), eq("36081"), isNull(), anyInt(), anyInt())).thenReturn(rows);

    mvc.perform(get("/bin-table/rows").param("bin", "4023").param("abi", "36081").param("page", "0"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rows[0].PartitionKey").value("402360"))
        // 19-digit values must stay strings: JSON numbers would lose digits in the browser
        .andExpect(jsonPath("$.rows[0].LOW_RANGE").value("4023600000000000000"))
        .andExpect(jsonPath("$.page_info.total_pages").value(1));
  }

  @Test
  void rowsRejectsAMissingPageAndANonPositiveLimit() throws Exception {
    mvc.perform(get("/bin-table/rows")).andExpect(status().isBadRequest());
    mvc.perform(get("/bin-table/rows").param("page", "0").param("limit", "0"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void analyzeAddReturnsThePlanAndRequiresAFile() throws Exception {
    AddAnalysis analysis =
        AddAnalysis.builder()
            .info(info())
            .fingerprint("abc")
            .accepted(true)
            .toInsert(List.of(Map.of("PartitionKey", "402360", "LOW_RANGE", "4023600000000000000")))
            .insertRows(List.of(2))
            .toDelete(List.of())
            .abisReplaced(List.of())
            .errors(List.of())
            .warnings(List.of())
            .summaryByCode(Map.of())
            .overlaps(List.of())
            .build();
    when(service.analyzeAdd(any(), anyBoolean())).thenReturn(analysis);
    MockMultipartFile file = new MockMultipartFile("file", "psp.xlsx", "application/octet-stream", new byte[] {1});

    mvc.perform(multipart("/bin-table/add/analyze").file(file))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accepted").value(true))
        .andExpect(jsonPath("$.fingerprint").value("abc"))
        .andExpect(jsonPath("$.to_insert[0].LOW_RANGE").value("4023600000000000000"));

    mvc.perform(multipart("/bin-table/add/analyze")).andExpect(status().isBadRequest());
  }
}
