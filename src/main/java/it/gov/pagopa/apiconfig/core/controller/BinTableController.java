package it.gov.pagopa.apiconfig.core.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import it.gov.pagopa.apiconfig.core.bintable.excel.AddAnalysisReportWriter;
import it.gov.pagopa.apiconfig.core.model.ProblemJson;
import it.gov.pagopa.apiconfig.core.model.bintable.AddAnalysis;
import it.gov.pagopa.apiconfig.core.model.bintable.ApplyResult;
import it.gov.pagopa.apiconfig.core.model.bintable.BackupDto;
import it.gov.pagopa.apiconfig.core.model.bintable.BackupList;
import it.gov.pagopa.apiconfig.core.model.bintable.BackupRequest;
import it.gov.pagopa.apiconfig.core.model.bintable.BinTableInfo;
import it.gov.pagopa.apiconfig.core.model.bintable.BinTableRows;
import it.gov.pagopa.apiconfig.core.model.bintable.ChangeSetAnalysis;
import it.gov.pagopa.apiconfig.core.model.bintable.ChangeSetApplyRequest;
import it.gov.pagopa.apiconfig.core.model.bintable.ChangeSetRequest;
import it.gov.pagopa.apiconfig.core.model.bintable.MigrateAnalysis;
import it.gov.pagopa.apiconfig.core.model.bintable.RestoreAnalysis;
import it.gov.pagopa.apiconfig.core.model.bintable.RestoreAnalyzeRequest;
import it.gov.pagopa.apiconfig.core.model.bintable.RestoreApplyRequest;
import it.gov.pagopa.apiconfig.core.service.BinTableService;
import it.gov.pagopa.apiconfig.core.service.BinTableWriteService;
import javax.validation.Valid;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Positive;
import javax.validation.constraints.PositiveOrZero;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * BIN table of afm-calculator (read-only): browse it and preview what a PSP Excel would do. The
 * environment is fixed by the deployment, never chosen by the caller.
 */
@RestController()
@RequestMapping(path = "/bin-table")
@Tag(name = "BIN Table", description = "BIN ranges used by afm-calculator")
@Validated
public class BinTableController {

  private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

  @Autowired private BinTableService binTableService;

  @Autowired private BinTableWriteService binTableWriteService;

  @Operation(
      summary = "Get the environment, table and storage account served by this instance",
      security = {
        @SecurityRequirement(name = "ApiKey"),
        @SecurityRequirement(name = "Authorization")
      },
      tags = {"BIN Table"})
  @ApiResponses(
      value = {
        @ApiResponse(
            responseCode = "200",
            description = "OK",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = BinTableInfo.class))),
        @ApiResponse(responseCode = "401", description = "Unauthorized", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "403", description = "Forbidden", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "429", description = "Too many requests", content = @Content(schema = @Schema())),
        @ApiResponse(
            responseCode = "500",
            description = "Service unavailable",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "503",
            description = "BIN table not configured for this environment",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class)))
      })
  @GetMapping(value = "/info", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<BinTableInfo> getInfo() {
    return ResponseEntity.ok(binTableService.info());
  }

  @Operation(
      summary = "Get the rows of the BIN table",
      security = {
        @SecurityRequirement(name = "ApiKey"),
        @SecurityRequirement(name = "Authorization")
      },
      tags = {"BIN Table"})
  @ApiResponses(
      value = {
        @ApiResponse(
            responseCode = "200",
            description = "OK",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = BinTableRows.class))),
        @ApiResponse(
            responseCode = "400",
            description = "Bad Request",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(responseCode = "401", description = "Unauthorized", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "403", description = "Forbidden", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "429", description = "Too many requests", content = @Content(schema = @Schema())),
        @ApiResponse(
            responseCode = "500",
            description = "Service unavailable",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "503",
            description = "BIN table not configured for this environment",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class)))
      })
  @GetMapping(value = "/rows", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<BinTableRows> getRows(
      @Parameter(description = "Number of elements on one page. Default = 50")
          @RequestParam(required = false, defaultValue = "50")
          @Positive
          Integer limit,
      @Parameter(description = "Page number. Page value starts from 0", required = true)
          @RequestParam
          @PositiveOrZero
          Integer page,
      @Parameter(description = "Filter by BIN prefix (PartitionKey)")
          @RequestParam(required = false, name = "bin")
          String bin,
      @Parameter(description = "Filter by ABI prefix") @RequestParam(required = false, name = "abi")
          String abi,
      @Parameter(description = "Filter by circuit, any part of the name (ignoring case)")
          @RequestParam(required = false, name = "circuit")
          String circuit) {
    return ResponseEntity.ok(binTableService.rows(bin, abi, circuit, page, limit));
  }

  @Operation(
      summary =
          "Analyze a PSP Excel file: shows what add would do (dry-run). Nothing is written and the"
              + " file is not stored",
      security = {
        @SecurityRequirement(name = "ApiKey"),
        @SecurityRequirement(name = "Authorization")
      },
      tags = {"BIN Table"})
  @ApiResponses(
      value = {
        @ApiResponse(
            responseCode = "200",
            description = "Analysis; accepted=false when the file has blocking errors",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = AddAnalysis.class))),
        @ApiResponse(
            responseCode = "400",
            description = "Bad Request",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(responseCode = "401", description = "Unauthorized", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "403", description = "Forbidden", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "429", description = "Too many requests", content = @Content(schema = @Schema())),
        @ApiResponse(
            responseCode = "500",
            description = "Service unavailable",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "503",
            description = "BIN table not configured for this environment",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class)))
      })
  @PostMapping(
      value = "/add/analyze",
      consumes = {MediaType.MULTIPART_FORM_DATA_VALUE},
      produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<AddAnalysis> analyzeAdd(
      @NotNull
          @Parameter(
              description = "PSP Excel (.xlsx) with the BINs to add",
              required = true,
              content = @Content(mediaType = MediaType.APPLICATION_OCTET_STREAM_VALUE))
          @RequestParam("file")
          MultipartFile file,
      @Parameter(description = "Replace every row of the ABIs present in the file. Default = false")
          @RequestParam(required = false, defaultValue = "false")
          boolean update) {
    return ResponseEntity.ok(binTableService.analyzeAdd(file, update));
  }

  @Operation(
      summary =
          "Analyzes a PSP Excel like add/analyze and returns the result as an Excel report (errors, warnings"
              + " and overlapping ranges) to hand to the PSP. Nothing is written",
      security = {
        @SecurityRequirement(name = "ApiKey"),
        @SecurityRequirement(name = "Authorization")
      },
      tags = {"BIN Table"})
  @ApiResponses(
      value = {
        @ApiResponse(
            responseCode = "200",
            description = "The report, an .xlsx file",
            content =
                @Content(
                    mediaType = XLSX,
                    schema = @Schema(type = "string", format = "binary"))),
        @ApiResponse(responseCode = "400", description = "Bad Request", content = @Content(schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(responseCode = "401", description = "Unauthorized", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "403", description = "Forbidden", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "429", description = "Too many requests", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "500", description = "Service unavailable", content = @Content(schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(responseCode = "503", description = "BIN table not configured for this environment", content = @Content(schema = @Schema(implementation = ProblemJson.class)))
      })
  @PostMapping(
      value = "/add/analyze/report",
      consumes = {MediaType.MULTIPART_FORM_DATA_VALUE},
      produces = XLSX)
  public ResponseEntity<byte[]> analyzeAddReport(
      @NotNull
          @Parameter(
              description = "PSP Excel (.xlsx) with the BINs to add",
              required = true,
              content = @Content(mediaType = MediaType.APPLICATION_OCTET_STREAM_VALUE))
          @RequestParam("file")
          MultipartFile file,
      @Parameter(description = "Replace every row of the ABIs present in the file. Default = false")
          @RequestParam(required = false, defaultValue = "false")
          boolean update) {
    byte[] report = AddAnalysisReportWriter.write(binTableService.analyzeAdd(file, update));
    return ResponseEntity.ok()
        .header(
            HttpHeaders.CONTENT_DISPOSITION,
            ContentDisposition.attachment().filename(reportName(file.getOriginalFilename())).build().toString())
        .contentType(MediaType.parseMediaType(XLSX))
        .body(report);
  }

  /**
   * Name of the report: the name of the uploaded file without extension plus "-report.xlsx". The name comes from the
   * caller, so only letters, digits, dot, dash and underscore survive.
   */
  private static String reportName(String originalFilename) {
    String base = originalFilename == null ? "" : originalFilename;
    int dot = base.lastIndexOf('.');
    String safe = (dot > 0 ? base.substring(0, dot) : base).replaceAll("[^A-Za-z0-9._-]", "_");
    safe = safe.replaceAll("^\\.+", "");
    return (safe.isEmpty() ? "analisi" : safe.substring(0, Math.min(safe.length(), 80))) + "-report.xlsx";
  }

  @Operation(
      summary =
          "Apply a PSP Excel: stores a backup of the table (with the name of the file), then adds the"
              + " rows. Fails with 409 if the table changed after the analysis",
      security = {
        @SecurityRequirement(name = "ApiKey"),
        @SecurityRequirement(name = "Authorization")
      },
      tags = {"BIN Table"})
  @ApiResponses(
      value = {
        @ApiResponse(
            responseCode = "200",
            description = "Outcome; completed=false when a write stopped halfway (the backup is the way back)",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ApplyResult.class))),
        @ApiResponse(
            responseCode = "400",
            description = "Bad Request",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(responseCode = "401", description = "Unauthorized", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "403", description = "Forbidden", content = @Content(schema = @Schema())),
        @ApiResponse(
            responseCode = "409",
            description = "The table changed after the analysis: analyze again",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "422",
            description = "The file has blocking errors: nothing was written",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(responseCode = "429", description = "Too many requests", content = @Content(schema = @Schema())),
        @ApiResponse(
            responseCode = "500",
            description = "Service unavailable or backup failed (nothing written)",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "503",
            description = "BIN table not configured for this environment",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class)))
      })
  @PostMapping(
      value = "/add/apply",
      consumes = {MediaType.MULTIPART_FORM_DATA_VALUE},
      produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<ApplyResult> applyAdd(
      @NotNull
          @Parameter(
              description = "PSP Excel (.xlsx) with the BINs to add",
              required = true,
              content = @Content(mediaType = MediaType.APPLICATION_OCTET_STREAM_VALUE))
          @RequestParam("file")
          MultipartFile file,
      @Parameter(description = "Replace every row of the ABIs present in the file. Default = false")
          @RequestParam(required = false, defaultValue = "false")
          boolean update,
      @Parameter(description = "Fingerprint returned by the analysis of the same file", required = true)
          @RequestParam("fingerprint")
          @NotBlank
          String fingerprint,
      @Parameter(description = "Free text stored with the backup (max 200 characters)")
          @RequestParam(required = false)
          String label) {
    return ResponseEntity.ok(binTableWriteService.applyAdd(file, update, fingerprint, label));
  }

  @Operation(
      summary = "Take a backup of the BIN table now",
      security = {
        @SecurityRequirement(name = "ApiKey"),
        @SecurityRequirement(name = "Authorization")
      },
      tags = {"BIN Table"})
  @ApiResponses(
      value = {
        @ApiResponse(
            responseCode = "200",
            description = "The backup that was stored",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = BackupDto.class))),
        @ApiResponse(
            responseCode = "400",
            description = "Bad Request",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(responseCode = "401", description = "Unauthorized", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "403", description = "Forbidden", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "429", description = "Too many requests", content = @Content(schema = @Schema())),
        @ApiResponse(
            responseCode = "500",
            description = "Service unavailable or backup failed",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "503",
            description = "BIN table not configured for this environment",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class)))
      })
  @PostMapping(value = "/backups", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<BackupDto> createBackup(@RequestBody(required = false) BackupRequest request) {
    return ResponseEntity.ok(
        binTableWriteService.createManualBackup(request == null ? null : request.getLabel()));
  }

  @Operation(
      summary = "List the backups of the BIN table, newest first, one page at a time",
      security = {
        @SecurityRequirement(name = "ApiKey"),
        @SecurityRequirement(name = "Authorization")
      },
      tags = {"BIN Table"})
  @ApiResponses(
      value = {
        @ApiResponse(
            responseCode = "200",
            description = "OK",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = BackupList.class))),
        @ApiResponse(
            responseCode = "400",
            description = "Bad Request",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(responseCode = "401", description = "Unauthorized", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "403", description = "Forbidden", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "429", description = "Too many requests", content = @Content(schema = @Schema())),
        @ApiResponse(
            responseCode = "500",
            description = "Service unavailable",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "503",
            description = "BIN table not configured for this environment",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class)))
      })
  @GetMapping(value = "/backups", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<BackupList> getBackups(
      @Parameter(description = "From (ISO-8601 date or date-time; no offset means UTC)")
          @RequestParam(required = false)
          String from,
      @Parameter(description = "To (same format); a date alone includes that whole day")
          @RequestParam(required = false)
          String to,
      @Parameter(description = "Number of elements on one page. Default = 50")
          @RequestParam(required = false, defaultValue = "50")
          @Positive
          Integer limit,
      @Parameter(description = "Page number. Page value starts from 0")
          @RequestParam(required = false, defaultValue = "0")
          @PositiveOrZero
          Integer page) {
    return ResponseEntity.ok(binTableWriteService.listBackups(from, to, page, limit));
  }

  @Operation(
      summary =
          "Delete one backup of the BIN table. This cannot be undone: the backup is gone for good",
      security = {
        @SecurityRequirement(name = "ApiKey"),
        @SecurityRequirement(name = "Authorization")
      },
      tags = {"BIN Table"})
  @ApiResponses(
      value = {
        @ApiResponse(responseCode = "204", description = "Deleted", content = @Content(schema = @Schema())),
        @ApiResponse(
            responseCode = "404",
            description = "No backup with this name in the table of this environment",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(responseCode = "401", description = "Unauthorized", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "403", description = "Forbidden", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "429", description = "Too many requests", content = @Content(schema = @Schema())),
        @ApiResponse(
            responseCode = "500",
            description = "Service unavailable",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "503",
            description = "BIN table not configured for this environment",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class)))
      })
  @DeleteMapping(value = "/backups/{backupName:.+}")
  public ResponseEntity<Void> deleteBackup(
      @Parameter(
              description =
                  "File name of the backup, as in the list: yyyyMMddTHHmmssZ_operation.csv",
              required = true)
          @PathVariable("backupName")
          String backupName) {
    binTableWriteService.deleteBackup(backupName);
    return ResponseEntity.noContent().build();
  }

  @Operation(
      summary =
          "Analyze a migrate CSV (BIN;ABI_FROM;ABI_TO): shows what migrate would do (dry-run). Nothing"
              + " is written and the file is not stored",
      security = {
        @SecurityRequirement(name = "ApiKey"),
        @SecurityRequirement(name = "Authorization")
      },
      tags = {"BIN Table"})
  @ApiResponses(
      value = {
        @ApiResponse(
            responseCode = "200",
            description = "Analysis; accepted=false when the file has blocking errors",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = MigrateAnalysis.class))),
        @ApiResponse(
            responseCode = "400",
            description = "Bad Request",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(responseCode = "401", description = "Unauthorized", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "403", description = "Forbidden", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "429", description = "Too many requests", content = @Content(schema = @Schema())),
        @ApiResponse(
            responseCode = "500",
            description = "Service unavailable",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "503",
            description = "BIN table not configured for this environment",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class)))
      })
  @PostMapping(
      value = "/migrate/analyze",
      consumes = {MediaType.MULTIPART_FORM_DATA_VALUE},
      produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<MigrateAnalysis> analyzeMigrate(
      @NotNull
          @Parameter(
              description = "CSV (;-delimited, UTF-8) with the columns BIN, ABI_FROM, ABI_TO",
              required = true,
              content = @Content(mediaType = MediaType.APPLICATION_OCTET_STREAM_VALUE))
          @RequestParam("file")
          MultipartFile file) {
    return ResponseEntity.ok(binTableWriteService.analyzeMigrate(file));
  }

  @Operation(
      summary =
          "Apply a migrate CSV: stores a backup of the table (with the name of the file), then changes"
              + " the ABI of the rows. Fails with 409 if the table changed after the analysis",
      security = {
        @SecurityRequirement(name = "ApiKey"),
        @SecurityRequirement(name = "Authorization")
      },
      tags = {"BIN Table"})
  @ApiResponses(
      value = {
        @ApiResponse(
            responseCode = "200",
            description = "Outcome; completed=false when a write stopped halfway (the backup is the way back)",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ApplyResult.class))),
        @ApiResponse(
            responseCode = "400",
            description = "Bad Request",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(responseCode = "401", description = "Unauthorized", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "403", description = "Forbidden", content = @Content(schema = @Schema())),
        @ApiResponse(
            responseCode = "409",
            description = "The table changed after the analysis: analyze again",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "422",
            description = "The file has blocking errors: nothing was written",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(responseCode = "429", description = "Too many requests", content = @Content(schema = @Schema())),
        @ApiResponse(
            responseCode = "500",
            description = "Service unavailable or backup failed (nothing written)",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "503",
            description = "BIN table not configured for this environment",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class)))
      })
  @PostMapping(
      value = "/migrate/apply",
      consumes = {MediaType.MULTIPART_FORM_DATA_VALUE},
      produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<ApplyResult> applyMigrate(
      @NotNull
          @Parameter(
              description = "CSV (;-delimited, UTF-8) with the columns BIN, ABI_FROM, ABI_TO",
              required = true,
              content = @Content(mediaType = MediaType.APPLICATION_OCTET_STREAM_VALUE))
          @RequestParam("file")
          MultipartFile file,
      @Parameter(description = "Fingerprint returned by the analysis of the same file", required = true)
          @RequestParam("fingerprint")
          @NotBlank
          String fingerprint,
      @Parameter(description = "Free text stored with the backup (max 200 characters)")
          @RequestParam(required = false)
          String label) {
    return ResponseEntity.ok(binTableWriteService.applyMigrate(file, fingerprint, label));
  }

  @Operation(
      summary =
          "Analyze a restore: checks the integrity of the backup and shows what would change in the"
              + " table (dry-run). Nothing is written",
      security = {
        @SecurityRequirement(name = "ApiKey"),
        @SecurityRequirement(name = "Authorization")
      },
      tags = {"BIN Table"})
  @ApiResponses(
      value = {
        @ApiResponse(
            responseCode = "200",
            description = "Analysis; accepted=false when a blocking error exists (RST-E04)",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = RestoreAnalysis.class))),
        @ApiResponse(
            responseCode = "400",
            description = "Bad Request",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "404",
            description = "No backup with that name (RST-E01)",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "422",
            description = "The backup is corrupted or malformed (RST-E02, RST-E03)",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(responseCode = "401", description = "Unauthorized", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "403", description = "Forbidden", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "429", description = "Too many requests", content = @Content(schema = @Schema())),
        @ApiResponse(
            responseCode = "500",
            description = "Service unavailable or backup failed (nothing written)",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "503",
            description = "BIN table not configured for this environment",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class)))
      })
  @PostMapping(
      value = "/restore/analyze",
      consumes = MediaType.APPLICATION_JSON_VALUE,
      produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<RestoreAnalysis> analyzeRestore(@RequestBody @Valid RestoreAnalyzeRequest request) {
    return ResponseEntity.ok(binTableWriteService.analyzeRestore(request.getBackupName()));
  }

  @Operation(
      summary =
          "Restore the whole table to a backup. A pre-restore backup of the current state is stored"
              + " first. Fails with 409 if the table changed after the analysis",
      security = {
        @SecurityRequirement(name = "ApiKey"),
        @SecurityRequirement(name = "Authorization")
      },
      tags = {"BIN Table"})
  @ApiResponses(
      value = {
        @ApiResponse(
            responseCode = "200",
            description = "Outcome; completed=false when a write stopped halfway (run it again)",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ApplyResult.class))),
        @ApiResponse(
            responseCode = "400",
            description = "Bad Request",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "404",
            description = "No backup with that name (RST-E01)",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "409",
            description = "The table changed after the analysis: analyze again",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "422",
            description = "The backup is corrupted, malformed or has a blocking error (RST-E02..E04)",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(responseCode = "401", description = "Unauthorized", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "403", description = "Forbidden", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "429", description = "Too many requests", content = @Content(schema = @Schema())),
        @ApiResponse(
            responseCode = "500",
            description = "Service unavailable or backup failed (nothing written)",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "503",
            description = "BIN table not configured for this environment",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class)))
      })
  @PostMapping(
      value = "/restore/apply",
      consumes = MediaType.APPLICATION_JSON_VALUE,
      produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<ApplyResult> applyRestore(@RequestBody @Valid RestoreApplyRequest request) {
    return ResponseEntity.ok(
        binTableWriteService.applyRestore(request.getBackupName(), request.getFingerprint(), request.getLabel()));
  }

  @Operation(
      summary =
          "Analyze a set of manual row changes (insert, update, delete): shows what would change and"
              + " the problems found (ROW- and ADD- codes). Nothing is written",
      security = {
        @SecurityRequirement(name = "ApiKey"),
        @SecurityRequirement(name = "Authorization")
      },
      tags = {"BIN Table"})
  @ApiResponses(
      value = {
        @ApiResponse(
            responseCode = "200",
            description = "Analysis; accepted=false when a blocking error exists",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ChangeSetAnalysis.class))),
        @ApiResponse(
            responseCode = "400",
            description = "Bad Request",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(responseCode = "401", description = "Unauthorized", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "403", description = "Forbidden", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "429", description = "Too many requests", content = @Content(schema = @Schema())),
        @ApiResponse(
            responseCode = "500",
            description = "Service unavailable or backup failed (nothing written)",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "503",
            description = "BIN table not configured for this environment",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class)))
      })
  @PostMapping(
      value = "/changes/analyze",
      consumes = MediaType.APPLICATION_JSON_VALUE,
      produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<ChangeSetAnalysis> analyzeChanges(@RequestBody @Valid ChangeSetRequest request) {
    return ResponseEntity.ok(binTableWriteService.analyzeChanges(request.toChangeSet()));
  }

  @Operation(
      summary =
          "Apply a set of manual row changes: stores a row-edit backup of the table first, then writes."
              + " Fails with 409 if the table changed after the analysis",
      security = {
        @SecurityRequirement(name = "ApiKey"),
        @SecurityRequirement(name = "Authorization")
      },
      tags = {"BIN Table"})
  @ApiResponses(
      value = {
        @ApiResponse(
            responseCode = "200",
            description = "Outcome; completed=false when a write failed (the backup is the way back)",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ApplyResult.class))),
        @ApiResponse(
            responseCode = "400",
            description = "Bad Request",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "409",
            description = "The table changed after the analysis: analyze again",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "422",
            description = "The change set has blocking errors: nothing was written",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(responseCode = "401", description = "Unauthorized", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "403", description = "Forbidden", content = @Content(schema = @Schema())),
        @ApiResponse(responseCode = "429", description = "Too many requests", content = @Content(schema = @Schema())),
        @ApiResponse(
            responseCode = "500",
            description = "Service unavailable or backup failed (nothing written)",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class))),
        @ApiResponse(
            responseCode = "503",
            description = "BIN table not configured for this environment",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ProblemJson.class)))
      })
  @PostMapping(
      value = "/changes/apply",
      consumes = MediaType.APPLICATION_JSON_VALUE,
      produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<ApplyResult> applyChanges(@RequestBody @Valid ChangeSetApplyRequest request) {
    return ResponseEntity.ok(
        binTableWriteService.applyChanges(request.toChangeSet(), request.getFingerprint(), request.getLabel()));
  }
}
