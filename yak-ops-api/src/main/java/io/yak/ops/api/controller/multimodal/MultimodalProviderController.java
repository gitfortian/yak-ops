package io.yak.ops.api.controller.multimodal;

import io.yak.ops.api.audit.OperatorLog;
import io.yak.ops.api.audit.enums.AuditType;
import io.yak.ops.api.controller.BaseController;
import io.yak.ops.api.service.ProjectService;
import io.yak.ops.api.utils.Result;
import io.yak.ops.common.constants.Constants;
import io.yak.ops.dao.entity.User;
import io.yak.ops.multimodal.api.dto.ProviderRequest;
import io.yak.ops.multimodal.api.vo.ProviderVO;
import io.yak.ops.multimodal.service.MultimodalProviderService;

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
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

@Tag(name = "MULTIMODAL_TAG")
@RestController
@RequiredArgsConstructor
@RequestMapping("projects/{projectCode}/multimodal/providers")
public class MultimodalProviderController extends BaseController {

    private final ProjectService projectService;
    private final MultimodalProviderService providerService;

    @Operation(summary = "listMultimodalProviders", description = "List multimodal model providers")
    @GetMapping
    public Result<List<ProviderVO>> listProviders(
                                                  @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                                  @PathVariable("projectCode") long projectCode) {
        projectService.checkProjectAndAuthThrowException(loginUser, projectCode, null);
        return Result.success(providerService.listProviders(projectCode));
    }

    @Operation(summary = "createMultimodalProvider", description = "Create a multimodal model provider")
    @PostMapping
    @OperatorLog(auditType = AuditType.MULTIMODAL_PROVIDER_CREATE)
    public Result<ProviderVO> createProvider(
                                             @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                             @PathVariable("projectCode") long projectCode,
                                             @RequestBody ProviderRequest request) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        return Result.success(providerService.createProvider(projectCode, request, loginUser.getUserName()));
    }

    @Operation(summary = "updateMultimodalProvider", description = "Update a multimodal model provider")
    @PutMapping("/{id}")
    @OperatorLog(auditType = AuditType.MULTIMODAL_PROVIDER_UPDATE)
    public Result<ProviderVO> updateProvider(
                                             @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                             @PathVariable("projectCode") long projectCode,
                                             @PathVariable("id") long id,
                                             @RequestBody ProviderRequest request) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        return Result.success(providerService.updateProvider(
                projectCode, id, request, loginUser.getUserName()));
    }

    @Operation(summary = "deleteMultimodalProvider", description = "Delete a multimodal model provider")
    @DeleteMapping("/{id}")
    @OperatorLog(auditType = AuditType.MULTIMODAL_PROVIDER_DELETE)
    public Result<Boolean> deleteProvider(
                                          @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                          @PathVariable("projectCode") long projectCode,
                                          @PathVariable("id") long id) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        providerService.deleteProvider(projectCode, id);
        return Result.success(true);
    }

    @Operation(summary = "testMultimodalProvider", description = "Test model provider connectivity")
    @PostMapping("/{id}/test")
    @OperatorLog(auditType = AuditType.MULTIMODAL_PROVIDER_TEST)
    public Result<Map<String, Object>> testProvider(
                                                    @Parameter(hidden = true) @RequestAttribute(Constants.SESSION_USER) User loginUser,
                                                    @PathVariable("projectCode") long projectCode,
                                                    @PathVariable("id") long id) {
        projectService.checkHasProjectWritePermissionThrowException(loginUser, projectCode);
        return Result.success(providerService.testProvider(projectCode, id));
    }
}
