package io.yak.ops.api.controller.multimodal;

import io.yak.ops.api.audit.OperatorLog;
import io.yak.ops.api.audit.enums.AuditType;
import io.yak.ops.api.controller.BaseController;
import io.yak.ops.api.service.ProjectService;
import io.yak.ops.api.utils.Result;
import io.yak.ops.common.constants.Constants;
import io.yak.ops.dao.entity.User;
import io.yak.ops.multimodal.api.dto.ImportRequest;
import io.yak.ops.multimodal.api.dto.SourceRequest;
import io.yak.ops.multimodal.api.dto.SourceScheduleRequest;
import io.yak.ops.multimodal.api.vo.SourceImportResultVO;
import io.yak.ops.multimodal.api.vo.SourceScanVO;
import io.yak.ops.multimodal.api.vo.SourceVO;
import io.yak.ops.multimodal.service.MultimodalSourceService;
import io.yak.ops.multimodal.source.RemoteObject;

import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

@Tag(name = "MULTIMODAL_TAG")
@RestController
@RequiredArgsConstructor
@RequestMapping("projects/{projectCode}/multimodal/sources")
public class MultimodalSourceController extends BaseController {

    private final ProjectService projectService;
    private final MultimodalSourceService sourceService;

    @Operation(summary = "listMultimodalSources", description = "List multimodal file source connections")
    @GetMapping
    public Result<List<SourceVO>> listSources(
                                              @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                              @PathVariable("projectCode") long projectCode) {
        projectService.checkProjectAndAuthThrowException(loginUser, projectCode, null);
        return Result.success(sourceService.listSources(projectCode));
    }

    @Operation(summary = "createMultimodalSource", description = "Create an object storage file source")
    @PostMapping
    @OperatorLog(auditType = AuditType.MULTIMODAL_SOURCE_CREATE)
    public Result<SourceVO> createSource(
                                         @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                         @PathVariable("projectCode") long projectCode,
                                         @RequestBody SourceRequest request) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        return Result.success(sourceService.createSource(projectCode, request, loginUser.getUserName()));
    }

    @Operation(summary = "updateMultimodalSource", description = "Update an object storage file source")
    @PutMapping("/{id}")
    @OperatorLog(auditType = AuditType.MULTIMODAL_SOURCE_UPDATE)
    public Result<SourceVO> updateSource(
                                         @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                         @PathVariable("projectCode") long projectCode,
                                         @PathVariable("id") long id,
                                         @RequestBody SourceRequest request) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        return Result.success(sourceService.updateSource(projectCode, id, request, loginUser.getUserName()));
    }

    @Operation(summary = "updateMultimodalSourceSchedule", description = "Update scheduled scan settings of a file source")
    @PutMapping("/{id}/schedule")
    @OperatorLog(auditType = AuditType.MULTIMODAL_SOURCE_SCHEDULE)
    public Result<SourceVO> updateSourceSchedule(
                                                 @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                                 @PathVariable("projectCode") long projectCode,
                                                 @PathVariable("id") long id,
                                                 @RequestBody SourceScheduleRequest request) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        return Result.success(sourceService.updateSchedule(projectCode, id, request, loginUser.getUserName()));
    }

    @Operation(summary = "deleteMultimodalSource", description = "Delete a file source")
    @DeleteMapping("/{id}")
    @OperatorLog(auditType = AuditType.MULTIMODAL_SOURCE_DELETE)
    public Result<Boolean> deleteSource(
                                        @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                        @PathVariable("projectCode") long projectCode,
                                        @PathVariable("id") long id) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        sourceService.deleteSource(projectCode, id);
        return Result.success(true);
    }

    @Operation(summary = "listMultimodalSourceObjects", description = "List objects under a source prefix")
    @GetMapping("/{id}/objects")
    public Result<List<RemoteObject>> listSourceObjects(
                                                        @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                                        @PathVariable("projectCode") long projectCode,
                                                        @PathVariable("id") long id,
                                                        @RequestParam(value = "prefix", required = false) String prefix,
                                                        @RequestParam(value = "maxObjects", required = false) Integer maxObjects) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        return Result.success(sourceService.listObjects(projectCode, id, prefix, maxObjects));
    }

    @Operation(summary = "testMultimodalSource", description = "Test file source connectivity")
    @PostMapping("/{id}/test")
    @OperatorLog(auditType = AuditType.MULTIMODAL_SOURCE_TEST)
    public Result<Map<String, Object>> testSource(
                                                  @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                                  @PathVariable("projectCode") long projectCode,
                                                  @PathVariable("id") long id) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        return Result.success(sourceService.testSource(projectCode, id));
    }

    @Operation(summary = "importMultimodalSource", description = "Start a paged import scan from a source into a multimodal dataset")
    @PostMapping("/{id}/import")
    @OperatorLog(auditType = AuditType.MULTIMODAL_SOURCE_IMPORT)
    public Result<SourceImportResultVO> importSource(
                                                     @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                                     @PathVariable("projectCode") long projectCode,
                                                     @PathVariable("id") long id,
                                                     @RequestBody ImportRequest request) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        return Result.success(sourceService.importObjects(projectCode, id, request, loginUser.getUserName()));
    }

    @Operation(summary = "listMultimodalSourceScans", description = "List recent scan sessions of a file source")
    @GetMapping("/{id}/scans")
    public Result<List<SourceScanVO>> listScans(
                                                @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                                @PathVariable("projectCode") long projectCode,
                                                @PathVariable("id") long id,
                                                @RequestParam(value = "limit", required = false) Integer limit) {
        projectService.checkProjectAndAuthThrowException(loginUser, projectCode, null);
        return Result.success(sourceService.listScans(projectCode, id, limit));
    }

    @Operation(summary = "resumeMultimodalSourceScan", description = "Process the next page of a scan session")
    @PostMapping("/{id}/scans/{scanId}/resume")
    @OperatorLog(auditType = AuditType.MULTIMODAL_SOURCE_SCAN_RESUME)
    public Result<SourceImportResultVO> resumeScan(
                                                   @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                                   @PathVariable("projectCode") long projectCode,
                                                   @PathVariable("id") long id,
                                                   @PathVariable("scanId") long scanId) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        return Result.success(sourceService.resumeScan(
                projectCode, id, scanId, loginUser.getUserName()));
    }

    @Operation(summary = "cancelMultimodalSourceScan", description = "Cancel an unfinished scan session")
    @PostMapping("/{id}/scans/{scanId}/cancel")
    @OperatorLog(auditType = AuditType.MULTIMODAL_SOURCE_SCAN_CANCEL)
    public Result<SourceScanVO> cancelScan(
                                           @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                           @PathVariable("projectCode") long projectCode,
                                           @PathVariable("id") long id,
                                           @PathVariable("scanId") long scanId) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        return Result.success(sourceService.cancelScan(projectCode, id, scanId));
    }
}
