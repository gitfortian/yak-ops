package io.yak.ops.api.controller.multimodal;

import io.yak.ops.api.controller.BaseController;
import io.yak.ops.api.service.ProjectService;
import io.yak.ops.api.utils.PageInfo;
import io.yak.ops.api.utils.Result;
import io.yak.ops.common.constants.Constants;
import io.yak.ops.dao.entity.User;
import io.yak.ops.multimodal.api.vo.JobVO;
import io.yak.ops.multimodal.api.vo.RunVO;
import io.yak.ops.multimodal.service.MultimodalDatasetService;
import io.yak.ops.multimodal.service.MultimodalJobService;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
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
@RequestMapping("projects/{projectCode}/multimodal")
public class MultimodalRunController extends BaseController {

    private final ProjectService projectService;
    private final MultimodalDatasetService datasetService;
    private final MultimodalJobService jobService;

    @Operation(summary = "listMultimodalRuns", description = "List multimodal processing runs")
    @GetMapping("/runs")
    public Result<PageInfo<RunVO>> listRuns(
                                            @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                            @PathVariable("projectCode") long projectCode,
                                            @RequestParam(value = "datasetId", required = false) Long datasetId,
                                            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
                                            @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        checkPageParams(pageNo, pageSize);
        projectService.checkProjectAndAuthThrowException(loginUser, projectCode, null);
        boolean includePrivate = projectService.hasProjectWritePermission(loginUser, projectCode);
        if (datasetId != null) {
            datasetService.requireVisible(projectCode, datasetId, loginUser.getUserName(), includePrivate);
        }
        return Result.success(PageInfo.of(jobService.listRuns(
                projectCode, datasetId, loginUser.getUserName(), includePrivate, pageNo, pageSize)));
    }

    @Operation(summary = "retryMultimodalRunFailedJobs", description = "Retry failed jobs of a multimodal run")
    @org.springframework.web.bind.annotation.PostMapping("/runs/{runId}/retry-failed")
    @io.yak.ops.api.audit.OperatorLog(auditType = io.yak.ops.api.audit.enums.AuditType.MULTIMODAL_RUN_RETRY)
    public Result<RunVO> retryFailedJobs(
                                         @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                         @PathVariable("projectCode") long projectCode,
                                         @PathVariable("runId") long runId) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        boolean includePrivate = projectService.hasProjectWritePermission(loginUser, projectCode);
        return Result.success(jobService.retryFailedJobs(
                projectCode, runId, loginUser.getUserName(), includePrivate, loginUser.getUserName()));
    }

    @Operation(summary = "listMultimodalRunJobs", description = "List jobs of a multimodal run")
    @GetMapping("/runs/{runId}/jobs")
    public Result<List<JobVO>> listJobs(
                                        @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                        @PathVariable("projectCode") long projectCode,
                                        @PathVariable("runId") long runId) {
        projectService.checkProjectAndAuthThrowException(loginUser, projectCode, null);
        boolean includePrivate = projectService.hasProjectWritePermission(loginUser, projectCode);
        return Result.success(jobService.listJobs(projectCode, runId, loginUser.getUserName(), includePrivate));
    }
}
