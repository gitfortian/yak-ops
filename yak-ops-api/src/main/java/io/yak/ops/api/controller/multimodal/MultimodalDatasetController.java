package io.yak.ops.api.controller.multimodal;

import io.yak.ops.api.audit.OperatorLog;
import io.yak.ops.api.audit.enums.AuditType;
import io.yak.ops.api.controller.BaseController;
import io.yak.ops.api.service.ProjectService;
import io.yak.ops.api.utils.PageInfo;
import io.yak.ops.api.utils.Result;
import io.yak.ops.common.constants.Constants;
import io.yak.ops.dao.entity.User;
import io.yak.ops.multimodal.api.dto.DatasetRequest;
import io.yak.ops.multimodal.api.dto.SearchRequest;
import io.yak.ops.multimodal.api.vo.DatasetStatsVO;
import io.yak.ops.multimodal.api.vo.DatasetVO;
import io.yak.ops.multimodal.api.vo.RunVO;
import io.yak.ops.multimodal.api.vo.SearchResponse;
import io.yak.ops.multimodal.service.MultimodalDatasetService;
import io.yak.ops.multimodal.service.MultimodalRetrievalService;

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
@RequestMapping("projects/{projectCode}/multimodal/datasets")
public class MultimodalDatasetController extends BaseController {

    private final ProjectService projectService;
    private final MultimodalDatasetService datasetService;
    private final MultimodalRetrievalService retrievalService;

    @Operation(summary = "listMultimodalDatasets", description = "List multimodal datasets in the project")
    @GetMapping
    public Result<PageInfo<DatasetVO>> listDatasets(
                                                    @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                                    @PathVariable("projectCode") long projectCode,
                                                    @RequestParam(value = "keyword", required = false) String keyword,
                                                    @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
                                                    @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        checkPageParams(pageNo, pageSize);
        projectService.checkProjectAndAuthThrowException(loginUser, projectCode, null);
        boolean includePrivate = projectService.hasProjectWritePermission(loginUser, projectCode);
        return Result.success(PageInfo.of(datasetService.listDatasets(
                projectCode, keyword, loginUser.getUserName(), includePrivate, pageNo, pageSize)));
    }

    @Operation(summary = "getMultimodalDataset", description = "Get multimodal dataset detail")
    @GetMapping("/{id}")
    public Result<DatasetVO> getDataset(
                                        @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                        @PathVariable("projectCode") long projectCode,
                                        @PathVariable("id") long id) {
        projectService.checkProjectAndAuthThrowException(loginUser, projectCode, null);
        boolean includePrivate = projectService.hasProjectWritePermission(loginUser, projectCode);
        return Result.success(datasetService.getDataset(projectCode, id, loginUser.getUserName(), includePrivate));
    }

    @Operation(summary = "createMultimodalDataset", description = "Create multimodal dataset")
    @PostMapping
    @OperatorLog(auditType = AuditType.MULTIMODAL_DATASET_CREATE)
    public Result<DatasetVO> createDataset(
                                           @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                           @PathVariable("projectCode") long projectCode,
                                           @RequestBody DatasetRequest request) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        return Result.success(datasetService.createDataset(projectCode, request, loginUser.getUserName()));
    }

    @Operation(summary = "updateMultimodalDataset", description = "Update multimodal dataset")
    @PutMapping("/{id}")
    @OperatorLog(auditType = AuditType.MULTIMODAL_DATASET_UPDATE)
    public Result<DatasetVO> updateDataset(
                                           @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                           @PathVariable("projectCode") long projectCode,
                                           @PathVariable("id") long id,
                                           @RequestBody DatasetRequest request) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        return Result.success(datasetService.updateDataset(projectCode, id, request, loginUser.getUserName()));
    }

    @Operation(summary = "deleteMultimodalDataset", description = "Delete multimodal dataset")
    @DeleteMapping("/{id}")
    @OperatorLog(auditType = AuditType.MULTIMODAL_DATASET_DELETE)
    public Result<Boolean> deleteDataset(
                                         @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                         @PathVariable("projectCode") long projectCode,
                                         @PathVariable("id") long id) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        datasetService.deleteDataset(projectCode, id, loginUser.getUserName());
        return Result.success(true);
    }

    @Operation(summary = "getMultimodalDatasetStats", description = "Get multimodal dataset processing quality overview")
    @GetMapping("/{id}/stats")
    public Result<DatasetStatsVO> getDatasetStats(
                                                  @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                                  @PathVariable("projectCode") long projectCode,
                                                  @PathVariable("id") long id) {
        projectService.checkProjectAndAuthThrowException(loginUser, projectCode, null);
        boolean includePrivate = projectService.hasProjectWritePermission(loginUser, projectCode);
        return Result.success(datasetService.getStats(projectCode, id, loginUser.getUserName(), includePrivate));
    }

    @Operation(summary = "setMultimodalDatasetEnabled", description = "Enable or disable a multimodal dataset")
    @PutMapping("/{id}/enabled")
    @OperatorLog(auditType = AuditType.MULTIMODAL_DATASET_ENABLE)
    public Result<DatasetVO> setDatasetEnabled(
                                               @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                               @PathVariable("projectCode") long projectCode,
                                               @PathVariable("id") long id,
                                               @RequestParam("enabled") boolean enabled) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        return Result.success(datasetService.setEnabled(projectCode, id, enabled));
    }

    @Operation(summary = "rebuildMultimodalDataset", description = "Rebuild multimodal dataset index")
    @PostMapping("/{id}/rebuild")
    @OperatorLog(auditType = AuditType.MULTIMODAL_DATASET_REBUILD)
    public Result<RunVO> rebuildDataset(
                                        @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                        @PathVariable("projectCode") long projectCode,
                                        @PathVariable("id") long id) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        return Result.success(datasetService.rebuild(projectCode, id, loginUser.getUserName()));
    }

    @Operation(summary = "searchMultimodalDataset", description = "Search chunks in a multimodal dataset")
    @PostMapping("/{id}/search")
    public Result<SearchResponse> searchDataset(
                                                @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                                @PathVariable("projectCode") long projectCode,
                                                @PathVariable("id") long id,
                                                @RequestBody SearchRequest request) {
        projectService.checkProjectAndAuthThrowException(loginUser, projectCode, null);
        boolean includePrivate = projectService.hasProjectWritePermission(loginUser, projectCode);
        return Result.success(retrievalService.search(
                projectCode, id, request, loginUser.getUserName(), includePrivate));
    }
}
