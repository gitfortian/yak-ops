package io.yak.ops.api.controller;

import io.yak.ops.api.audit.OperatorLog;
import io.yak.ops.api.audit.enums.AuditType;
import io.yak.ops.api.dto.mining.DataMiningTaskRequest;
import io.yak.ops.api.service.mining.DataMiningService;
import io.yak.ops.api.utils.PageInfo;
import io.yak.ops.api.utils.Result;
import io.yak.ops.api.vo.mining.DataMiningAlgorithmVO;
import io.yak.ops.api.vo.mining.DataMiningExecutionVO;
import io.yak.ops.api.vo.mining.DataMiningScheduleVO;
import io.yak.ops.api.vo.mining.DataMiningTaskVO;
import io.yak.ops.api.vo.mining.DataMiningTaskValidateVO;
import io.yak.ops.common.constants.Constants;
import io.yak.ops.dao.entity.User;

import java.time.LocalDateTime;
import java.util.Date;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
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
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

@Tag(name = "DATA_MINING_TAG")
@RestController
@RequiredArgsConstructor
@RequestMapping("/projects/{projectCode}/data-mining")
public class DataMiningController extends BaseController {

    private final DataMiningService dataMiningService;

    @Operation(summary = "listDataMiningAlgorithms")
    @GetMapping("/algorithms")
    public Result<List<DataMiningAlgorithmVO>> listAlgorithms(
                                                              @RequestAttribute(Constants.SESSION_USER) User user,
                                                              @PathVariable long projectCode) {
        return Result.success(dataMiningService.listAlgorithms(user, projectCode));
    }

    @Operation(summary = "getDataMiningAlgorithm")
    @GetMapping("/algorithms/{code}")
    public Result<DataMiningAlgorithmVO> getAlgorithm(
                                                      @RequestAttribute(Constants.SESSION_USER) User user,
                                                      @PathVariable long projectCode,
                                                      @PathVariable String code) {
        return Result.success(dataMiningService.getAlgorithm(user, projectCode, code));
    }

    @Operation(summary = "listDataMiningTasks")
    @GetMapping("/tasks")
    public Result<PageInfo<DataMiningTaskVO>> listTasks(
                                                        @RequestAttribute(Constants.SESSION_USER) User user,
                                                        @PathVariable long projectCode,
                                                        @RequestParam(required = false) String keyword,
                                                        @RequestParam(required = false) String algorithmCode,
                                                        @RequestParam(required = false) String status,
                                                        @RequestParam(defaultValue = "1") int pageNo,
                                                        @RequestParam(defaultValue = "20") int pageSize) {
        checkPageParams(pageNo, pageSize);
        return Result.success(dataMiningService.listTasks(user, projectCode, keyword, algorithmCode, status,
                pageNo, pageSize));
    }

    @Operation(summary = "getDataMiningTask")
    @GetMapping("/tasks/{id}")
    public Result<DataMiningTaskVO> getTask(
                                            @RequestAttribute(Constants.SESSION_USER) User user,
                                            @PathVariable long projectCode,
                                            @PathVariable long id) {
        return Result.success(dataMiningService.getTask(user, projectCode, id));
    }

    @Operation(summary = "createDataMiningTask")
    @PostMapping("/tasks")
    @OperatorLog(auditType = AuditType.DATA_MINING_TASK_CREATE)
    public Result<DataMiningTaskVO> createTask(
                                               @RequestAttribute(Constants.SESSION_USER) User user,
                                               @PathVariable long projectCode,
                                               @RequestBody DataMiningTaskRequest request) {
        return Result.success(dataMiningService.createTask(user, projectCode, request));
    }

    @Operation(summary = "updateDataMiningTask")
    @PutMapping("/tasks/{id}")
    @OperatorLog(auditType = AuditType.DATA_MINING_TASK_UPDATE)
    public Result<DataMiningTaskVO> updateTask(
                                               @RequestAttribute(Constants.SESSION_USER) User user,
                                               @PathVariable long projectCode,
                                               @PathVariable long id,
                                               @RequestBody DataMiningTaskRequest request) {
        return Result.success(dataMiningService.updateTask(user, projectCode, id, request));
    }

    @Operation(summary = "deleteDataMiningTask")
    @DeleteMapping("/tasks/{id}")
    @OperatorLog(auditType = AuditType.DATA_MINING_TASK_DELETE)
    public Result<Void> deleteTask(
                                   @RequestAttribute(Constants.SESSION_USER) User user,
                                   @PathVariable long projectCode,
                                   @PathVariable long id) {
        dataMiningService.deleteTask(user, projectCode, id);
        return Result.success();
    }

    @Operation(summary = "validateDataMiningTask")
    @PostMapping("/tasks/validate")
    public Result<DataMiningTaskValidateVO> validateTask(
                                                         @RequestAttribute(Constants.SESSION_USER) User user,
                                                         @PathVariable long projectCode,
                                                         @RequestBody DataMiningTaskRequest request) {
        return Result.success(dataMiningService.validateTask(user, projectCode, request));
    }

    @Operation(summary = "runDataMiningTask")
    @PostMapping("/tasks/{id}/run")
    @OperatorLog(auditType = AuditType.DATA_MINING_TASK_RUN)
    public Result<DataMiningExecutionVO> runTask(
                                                 @RequestAttribute(Constants.SESSION_USER) User user,
                                                 @PathVariable long projectCode,
                                                 @PathVariable long id) {
        return Result.success(dataMiningService.runTask(user, projectCode, id));
    }

    @Operation(summary = "getDataMiningTaskSchedule")
    @GetMapping("/tasks/{id}/schedule")
    public Result<DataMiningScheduleVO> getSchedule(
                                                   @RequestAttribute(Constants.SESSION_USER) User user,
                                                   @PathVariable long projectCode,
                                                   @PathVariable long id) {
        return Result.success(dataMiningService.getSchedule(user, projectCode, id));
    }

    @Operation(summary = "saveDataMiningTaskSchedule")
    @PutMapping("/tasks/{id}/schedule")
    @OperatorLog(auditType = AuditType.DATA_MINING_TASK_SCHEDULE)
    public Result<DataMiningScheduleVO> saveSchedule(
                                                     @RequestAttribute(Constants.SESSION_USER) User user,
                                                     @PathVariable long projectCode,
                                                     @PathVariable long id,
                                                     @RequestParam String schedule,
                                                     @RequestParam(defaultValue = "true") boolean enabled) {
        return Result.success(dataMiningService.saveSchedule(user, projectCode, id, schedule, enabled));
    }

    @Operation(summary = "listDataMiningExecutions")
    @GetMapping("/executions")
    public Result<PageInfo<DataMiningExecutionVO>> listExecutions(
                                                                  @RequestAttribute(Constants.SESSION_USER) User user,
                                                                  @PathVariable long projectCode,
                                                                  @RequestParam(required = false) Long taskId,
                                                                  @RequestParam(required = false) String algorithmCode,
                                                                  @RequestParam(required = false) String status,
                                                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startTime,
                                                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endTime,
                                                                  @RequestParam(defaultValue = "1") int pageNo,
                                                                  @RequestParam(defaultValue = "20") int pageSize) {
        checkPageParams(pageNo, pageSize);
        Date start = startTime == null ? null
                : Date.from(startTime.atZone(java.time.ZoneId.systemDefault()).toInstant());
        Date end = endTime == null ? null
                : Date.from(endTime.atZone(java.time.ZoneId.systemDefault()).toInstant());
        return Result.success(dataMiningService.listExecutions(user, projectCode, taskId, algorithmCode, status,
                start, end, pageNo, pageSize));
    }

    @Operation(summary = "getDataMiningExecution")
    @GetMapping("/executions/{executionNo}")
    public Result<DataMiningExecutionVO> getExecution(
                                                      @RequestAttribute(Constants.SESSION_USER) User user,
                                                      @PathVariable long projectCode,
                                                      @PathVariable String executionNo) {
        return Result.success(dataMiningService.getExecution(user, projectCode, executionNo));
    }

    @Operation(summary = "cancelDataMiningExecution")
    @PostMapping("/executions/{executionNo}/cancel")
    @OperatorLog(auditType = AuditType.DATA_MINING_EXECUTION_CANCEL)
    public Result<Void> cancelExecution(
                                        @RequestAttribute(Constants.SESSION_USER) User user,
                                        @PathVariable long projectCode,
                                        @PathVariable String executionNo) {
        dataMiningService.cancelExecution(user, projectCode, executionNo);
        return Result.success();
    }

    @Operation(summary = "rerunDataMiningExecution")
    @PostMapping("/executions/{executionNo}/rerun")
    @OperatorLog(auditType = AuditType.DATA_MINING_EXECUTION_RERUN)
    public Result<DataMiningExecutionVO> rerunExecution(
                                                        @RequestAttribute(Constants.SESSION_USER) User user,
                                                        @PathVariable long projectCode,
                                                        @PathVariable String executionNo,
                                                        @RequestParam(required = false) String engineType) {
        return Result.success(dataMiningService.rerunExecution(user, projectCode, executionNo, engineType));
    }
}
