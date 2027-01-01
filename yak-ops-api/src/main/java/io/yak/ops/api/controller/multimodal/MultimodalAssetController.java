package io.yak.ops.api.controller.multimodal;

import io.yak.ops.api.audit.OperatorLog;
import io.yak.ops.api.audit.enums.AuditType;
import io.yak.ops.api.controller.BaseController;
import io.yak.ops.api.service.MultimodalAssetFileService;
import io.yak.ops.api.service.ProjectService;
import io.yak.ops.api.utils.PageInfo;
import io.yak.ops.api.utils.Result;
import io.yak.ops.common.constants.Constants;
import io.yak.ops.dao.entity.User;
import io.yak.ops.multimodal.api.dto.BatchAssetRequest;
import io.yak.ops.multimodal.api.vo.AssetDetailVO;
import io.yak.ops.multimodal.api.vo.AssetVO;
import io.yak.ops.multimodal.service.MultimodalAssetService;

import java.util.Map;

import javax.servlet.http.HttpServletResponse;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

@Tag(name = "MULTIMODAL_TAG")
@RestController
@RequiredArgsConstructor
@RequestMapping("projects/{projectCode}/multimodal")
public class MultimodalAssetController extends BaseController {

    private final ProjectService projectService;
    private final MultimodalAssetService assetService;
    private final MultimodalAssetFileService assetFileService;

    @Operation(summary = "listMultimodalAssets", description = "List multimodal file assets")
    @GetMapping("/assets")
    public Result<PageInfo<AssetVO>> listAssets(
                                                @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                                @PathVariable("projectCode") long projectCode,
                                                @RequestParam(value = "datasetId", required = false) Long datasetId,
                                                @RequestParam(value = "keyword", required = false) String keyword,
                                                @RequestParam(value = "status", required = false) String status,
                                                @RequestParam(value = "modality", required = false) String modality,
                                                @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
                                                @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        checkPageParams(pageNo, pageSize);
        projectService.checkProjectAndAuthThrowException(loginUser, projectCode, null);
        boolean includePrivate = projectService.hasProjectWritePermission(loginUser, projectCode);
        return Result.success(PageInfo.of(assetService.listAssets(
                projectCode, datasetId, keyword, status, modality,
                loginUser.getUserName(), includePrivate, pageNo, pageSize)));
    }

    @Operation(summary = "uploadMultimodalAsset", description = "Upload a file asset into a multimodal dataset")
    @PostMapping(value = "/datasets/{datasetId}/assets", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @OperatorLog(auditType = AuditType.MULTIMODAL_ASSET_UPLOAD)
    public Result<AssetVO> uploadAsset(
                                       @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                       @PathVariable("projectCode") long projectCode,
                                       @PathVariable("datasetId") long datasetId,
                                       @RequestParam("file") MultipartFile file) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        return Result.success(assetService.upload(projectCode, datasetId, file, loginUser.getUserName()));
    }

    @Operation(summary = "getMultimodalAsset", description = "Get multimodal asset detail with versions, artifacts, chunks and lineage")
    @GetMapping("/assets/{assetId}")
    public Result<AssetDetailVO> getAsset(
                                          @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                          @PathVariable("projectCode") long projectCode,
                                          @PathVariable("assetId") long assetId) {
        projectService.checkProjectAndAuthThrowException(loginUser, projectCode, null);
        boolean includePrivate = projectService.hasProjectWritePermission(loginUser, projectCode);
        return Result.success(assetService.detail(projectCode, assetId, loginUser.getUserName(), includePrivate));
    }

    @Operation(summary = "downloadMultimodalAsset", description = "Download the original file of a multimodal asset")
    @GetMapping("/assets/{assetId}/download")
    public void downloadAsset(
                              @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                              @PathVariable("projectCode") long projectCode,
                              @PathVariable("assetId") long assetId,
                              HttpServletResponse response) {
        projectService.checkProjectAndAuthThrowException(loginUser, projectCode, null);
        boolean includePrivate = projectService.hasProjectWritePermission(loginUser, projectCode);
        assetFileService.download(projectCode, assetId, loginUser.getUserName(), includePrivate, response);
    }

    @Operation(summary = "batchReprocessMultimodalAssets", description = "Batch reprocess multimodal assets")
    @PostMapping("/assets/batch-reprocess")
    @OperatorLog(auditType = AuditType.MULTIMODAL_ASSET_REPROCESS)
    public Result<Map<String, Object>> batchReprocessAssets(
                                                            @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                                            @PathVariable("projectCode") long projectCode,
                                                            @RequestBody BatchAssetRequest request) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        return Result.success(assetService.batchReprocess(
                projectCode, request == null ? null : request.getAssetIds(), loginUser.getUserName()));
    }

    @Operation(summary = "batchDeleteMultimodalAssets", description = "Batch delete multimodal assets")
    @PostMapping("/assets/batch-delete")
    @OperatorLog(auditType = AuditType.MULTIMODAL_ASSET_DELETE)
    public Result<Map<String, Object>> batchDeleteAssets(
                                                        @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                                        @PathVariable("projectCode") long projectCode,
                                                        @RequestBody BatchAssetRequest request) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        return Result.success(assetService.batchDelete(
                projectCode, request == null ? null : request.getAssetIds(), loginUser.getUserName()));
    }

    @Operation(summary = "reprocessMultimodalAsset", description = "Re-run extraction and indexing for a multimodal asset")
    @PostMapping("/assets/{assetId}/reprocess")
    @OperatorLog(auditType = AuditType.MULTIMODAL_ASSET_REPROCESS)
    public Result<AssetVO> reprocessAsset(
                                          @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                          @PathVariable("projectCode") long projectCode,
                                          @PathVariable("assetId") long assetId) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        return Result.success(assetService.reprocess(projectCode, assetId, loginUser.getUserName()));
    }

    @Operation(summary = "deleteMultimodalAsset", description = "Delete a multimodal asset and its derived data")
    @DeleteMapping("/assets/{assetId}")
    @OperatorLog(auditType = AuditType.MULTIMODAL_ASSET_DELETE)
    public Result<Boolean> deleteAsset(
                                       @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                       @PathVariable("projectCode") long projectCode,
                                       @PathVariable("assetId") long assetId) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        assetService.delete(projectCode, assetId, loginUser.getUserName());
        return Result.success(true);
    }
}
