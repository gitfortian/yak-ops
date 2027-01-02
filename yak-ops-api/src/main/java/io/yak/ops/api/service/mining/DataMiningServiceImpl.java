package io.yak.ops.api.service.mining;

import io.yak.ops.api.dto.mining.DataMiningTaskRequest;
import io.yak.ops.api.dto.workflow.WorkflowTriggerRequest;
import io.yak.ops.api.enums.ExecuteType;
import io.yak.ops.api.enums.Status;
import io.yak.ops.api.exceptions.ServiceException;
import io.yak.ops.api.service.ExecutorService;
import io.yak.ops.api.service.ProjectService;
import io.yak.ops.api.service.SchedulerService;
import io.yak.ops.api.service.TaskInstanceService;
import io.yak.ops.api.service.WorkflowDefinitionService;
import io.yak.ops.api.service.impl.BaseServiceImpl;
import io.yak.ops.api.utils.PageInfo;
import io.yak.ops.api.vo.mining.DataMiningAlgorithmVO;
import io.yak.ops.api.vo.mining.DataMiningEngineVO;
import io.yak.ops.api.vo.mining.DataMiningExecutionVO;
import io.yak.ops.api.vo.mining.DataMiningScheduleVO;
import io.yak.ops.api.vo.mining.DataMiningTaskVO;
import io.yak.ops.api.vo.mining.DataMiningTaskValidateVO;
import io.yak.ops.common.constants.Constants;
import io.yak.ops.common.enums.CommandType;
import io.yak.ops.common.enums.FailureStrategy;
import io.yak.ops.common.enums.Flag;
import io.yak.ops.common.enums.MiningTaskStatus;
import io.yak.ops.common.enums.Priority;
import io.yak.ops.common.enums.ReleaseState;
import io.yak.ops.common.enums.TaskDependType;
import io.yak.ops.common.enums.TaskExecuteType;
import io.yak.ops.common.enums.TimeoutFlag;
import io.yak.ops.common.enums.WarningType;
import io.yak.ops.common.enums.WorkflowExecutionTypeEnum;
import io.yak.ops.common.utils.CodeGenerateUtils;
import io.yak.ops.common.utils.JSONUtils;
import io.yak.ops.dao.entity.DataSource;
import io.yak.ops.dao.entity.MiningExecutionPO;
import io.yak.ops.dao.entity.MiningTaskPO;
import io.yak.ops.dao.entity.Schedule;
import io.yak.ops.dao.entity.TaskDefinitionLog;
import io.yak.ops.dao.entity.User;
import io.yak.ops.dao.entity.WorkflowDefinition;
import io.yak.ops.dao.entity.WorkflowTaskRelationLog;
import io.yak.ops.dao.repository.DataSourceDao;
import io.yak.ops.dao.repository.ScheduleDao;
import io.yak.ops.dao.repository.TaskInstanceDao;
import io.yak.ops.dao.repository.WorkflowDefinitionDao;
import io.yak.ops.dao.repository.mining.MiningExecutionDao;
import io.yak.ops.dao.repository.mining.MiningTaskDao;
import io.yak.ops.mining.api.descriptor.MiningAlgorithmCatalog;
import io.yak.ops.mining.api.descriptor.MiningAlgorithmDescriptor;
import io.yak.ops.mining.api.descriptor.MiningOutputContract;
import io.yak.ops.mining.api.model.MiningInputSpec;
import io.yak.ops.mining.api.model.MiningLimits;
import io.yak.ops.mining.api.model.MiningOutputSpec;
import io.yak.ops.mining.api.model.MiningPlan;
import io.yak.ops.mining.api.support.MiningPlanValidator;
import io.yak.ops.mining.api.support.MiningSqlUtils;
import io.yak.ops.plugin.datasource.api.plugin.DataSourceClientProvider;
import io.yak.ops.plugin.datasource.api.utils.DataSourceUtils;
import io.yak.ops.service.mining.DataMiningExecutionService;
import io.yak.ops.spi.datasource.BaseConnectionParam;
import io.yak.ops.spi.enums.DbType;

import org.apache.commons.lang3.StringUtils;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class DataMiningServiceImpl extends BaseServiceImpl implements DataMiningService {

    private static final String TASK_TYPE = "DATA_MINING";
    private static final String DEFAULT_WORKER_GROUP = "default";
    private static final String DEFAULT_TENANT_CODE = "default";
    private static final int DEFAULT_MAX_ROWS = 100000;
    private static final long DEFAULT_MAX_INPUT_BYTES = 268435456L;
    private static final int DEFAULT_MEMORY_BUDGET_MB = 512;
    private static final int DEFAULT_TIMEOUT_SECONDS = 600;

    private final ProjectService projectService;
    private final MiningTaskDao miningTaskDao;
    private final MiningExecutionDao miningExecutionDao;
    private final DataSourceDao dataSourceDao;
    private final ScheduleDao scheduleDao;
    private final WorkflowDefinitionDao workflowDefinitionDao;
    private final WorkflowDefinitionService workflowDefinitionService;
    private final SchedulerService schedulerService;
    private final ExecutorService executorService;
    private final TaskInstanceService taskInstanceService;
    private final TaskInstanceDao taskInstanceDao;
    private final DataMiningExecutionService miningExecutionService;
    private final PlatformTransactionManager transactionManager;
    private final Environment environment;

    @Value("${yak-ops.mining.python.enabled:true}")
    private boolean pythonEnabled = true;
    @Value("${yak-ops.mining.python.max-rows:100000}")
    private int configuredMaxRows = DEFAULT_MAX_ROWS;
    @Value("${yak-ops.mining.python.max-input-bytes:268435456}")
    private long configuredMaxInputBytes = DEFAULT_MAX_INPUT_BYTES;
    @Value("${yak-ops.mining.python.memory-budget-mb:512}")
    private int configuredMemoryBudgetMb = DEFAULT_MEMORY_BUDGET_MB;
    @Value("${yak-ops.mining.python.default-timeout-seconds:600}")
    private int configuredTimeoutSeconds = DEFAULT_TIMEOUT_SECONDS;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public List<DataMiningAlgorithmVO> listAlgorithms(User user, long projectCode) {
        authorizeRead(user, projectCode);
        List<DataMiningAlgorithmVO> result = new ArrayList<>();
        for (MiningAlgorithmDescriptor descriptor : MiningAlgorithmCatalog.list()) {
            result.add(toAlgorithmVO(descriptor));
        }
        return result;
    }

    @Override
    public DataMiningAlgorithmVO getAlgorithm(User user, long projectCode, String code) {
        authorizeRead(user, projectCode);
        MiningAlgorithmDescriptor descriptor = MiningAlgorithmCatalog.get(code);
        if (descriptor == null) {
            throw badRequest("不支持的算法：" + code);
        }
        return toAlgorithmVO(descriptor);
    }

    @Override
    public PageInfo<DataMiningTaskVO> listTasks(User user, long projectCode, String keyword, String algorithmCode,
                                                String status, int pageNo, int pageSize) {
        authorizeRead(user, projectCode);
        IPage<MiningTaskPO> page = miningTaskDao.queryPage(new Page<>(pageNo, pageSize), projectCode,
                like(keyword), trimToNull(algorithmCode), trimToNull(status));
        List<DataMiningTaskVO> rows = new ArrayList<>();
        for (MiningTaskPO task : page.getRecords()) {
            rows.add(toTaskVO(task));
        }
        PageInfo<DataMiningTaskVO> result = PageInfo.of(pageNo, pageSize);
        result.setTotalList(rows);
        result.setTotal((int) page.getTotal());
        return result;
    }

    @Override
    public DataMiningTaskVO getTask(User user, long projectCode, long id) {
        authorizeRead(user, projectCode);
        return toTaskVO(requireTask(projectCode, id));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DataMiningTaskVO createTask(User user, long projectCode, DataMiningTaskRequest request) {
        authorizeWrite(user, projectCode);
        validateTaskName(projectCode, request, null);
        ValidatedTask validated = validateRequest(projectCode, request, false);
        if (!validated.errors.isEmpty()) {
            throw badRequest(String.join("；", validated.errors));
        }
        Date now = new Date();
        String actor = actor(user);
        MiningTaskPO task = new MiningTaskPO();
        task.setProjectCode(projectCode);
        task.setName(request.getName().trim());
        task.setAlgorithmCode(validated.descriptor.getCode());
        task.setEngineType(validated.engineType);
        task.setInputConfig(validated.inputConfigJson);
        task.setParamsJson(validated.paramsJson);
        task.setOutputConfig(validated.outputConfigJson);
        task.setWorkflowDefinitionCode(0L);
        task.setWorkerGroup(StringUtils.defaultIfBlank(request.getWorkerGroup(), DEFAULT_WORKER_GROUP));
        task.setTenantCode(StringUtils.defaultIfBlank(request.getTenantCode(), DEFAULT_TENANT_CODE));
        task.setStatus(MiningTaskStatus.ENABLED);
        task.setRevision(1);
        task.setRemark(truncate(request.getRemark(), 500));
        task.setCreatedBy(actor);
        task.setUpdatedBy(actor);
        task.setCreateTime(now);
        task.setUpdateTime(now);
        MiningTaskPO created = new TransactionTemplate(transactionManager).execute(status -> {
            miningTaskDao.insert(task);
            WorkflowDefinition workflow = createHiddenWorkflow(user, projectCode, task);
            task.setWorkflowDefinitionCode(workflow.getCode());
            task.setUpdateTime(new Date());
            miningTaskDao.updateById(task);
            return task;
        });
        if (created == null) {
            throw new ServiceException(Status.INTERNAL_SERVER_ERROR_ARGS);
        }
        try {
            workflowDefinitionService.onlineWorkflowDefinition(user, projectCode,
                    created.getWorkflowDefinitionCode());
        } catch (RuntimeException exception) {
            cleanupCreatedTask(user, projectCode, created, exception);
            throw exception;
        }
        return toTaskVO(created);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DataMiningTaskVO updateTask(User user, long projectCode, long id, DataMiningTaskRequest request) {
        authorizeWrite(user, projectCode);
        MiningTaskPO task = miningTaskDao.queryByIdAndProjectCodeForUpdate(id, projectCode);
        if (task == null) {
            throw new ServiceException(Status.RESOURCE_NOT_EXIST_OR_NO_PERMISSION);
        }
        if (request == null || request.getExpectedRevision() == null
                || !request.getExpectedRevision().equals(task.getRevision())) {
            throw badRequest("任务配置已被修改，请刷新后重试");
        }
        validateTaskName(projectCode, request, id);
        ValidatedTask validated = validateRequest(projectCode, request, false);
        if (!validated.errors.isEmpty()) {
            throw badRequest(String.join("；", validated.errors));
        }
        task.setName(request.getName().trim());
        task.setAlgorithmCode(validated.descriptor.getCode());
        task.setEngineType(validated.engineType);
        task.setInputConfig(validated.inputConfigJson);
        task.setParamsJson(validated.paramsJson);
        task.setOutputConfig(validated.outputConfigJson);
        task.setWorkerGroup(StringUtils.defaultIfBlank(request.getWorkerGroup(),
                StringUtils.defaultIfBlank(task.getWorkerGroup(), DEFAULT_WORKER_GROUP)));
        task.setTenantCode(StringUtils.defaultIfBlank(request.getTenantCode(),
                StringUtils.defaultIfBlank(task.getTenantCode(), DEFAULT_TENANT_CODE)));
        task.setRemark(truncate(request.getRemark(), 500));
        task.setRevision(task.getRevision() + 1);
        task.setUpdatedBy(actor(user));
        task.setUpdateTime(new Date());
        miningTaskDao.updateById(task);
        return toTaskVO(task);
    }

    @Override
    public void deleteTask(User user, long projectCode, long id) {
        authorizeWrite(user, projectCode);
        MiningTaskPO task = requireTask(projectCode, id);
        if (miningExecutionDao.existsActiveByTaskId(projectCode, id)) {
            throw badRequest("该挖掘任务存在运行中的执行记录，无法删除");
        }
        if (task.getWorkflowDefinitionCode() != null && task.getWorkflowDefinitionCode() > 0) {
            schedulerService.offlineSchedulerByWorkflowCode(task.getWorkflowDefinitionCode());
            WorkflowDefinition workflow = workflowDefinitionDao.queryByCode(task.getWorkflowDefinitionCode())
                    .orElse(null);
            if (workflow != null) {
                if (workflow.getProjectCode() != projectCode) {
                    throw new ServiceException(Status.RESOURCE_NOT_EXIST_OR_NO_PERMISSION);
                }
                if (workflow.getReleaseState() == ReleaseState.ONLINE) {
                    workflowDefinitionService.offlineWorkflowDefinition(user, projectCode,
                            task.getWorkflowDefinitionCode());
                }
            }
            new TransactionTemplate(transactionManager).execute(status -> {
                if (workflow != null) {
                    workflowDefinitionService.deleteWorkflowDefinitionByCode(user,
                            task.getWorkflowDefinitionCode());
                }
                miningTaskDao.deleteByIdAndProjectCode(id, projectCode);
                return null;
            });
        } else {
            miningTaskDao.deleteByIdAndProjectCode(id, projectCode);
        }
    }

    @Override
    public DataMiningTaskValidateVO validateTask(User user, long projectCode, DataMiningTaskRequest request) {
        authorizeRead(user, projectCode);
        ValidatedTask validated = validateRequest(projectCode, request, true);
        DataMiningTaskValidateVO vo = DataMiningTaskValidateVO.builder()
                .valid(validated.errors.isEmpty())
                .errors(validated.errors)
                .warnings(validated.warnings)
                .estimatedRows(validated.estimatedRows)
                .estimatedMemoryMb(validated.estimatedMemoryMb)
                .featureCount(validated.featureCount)
                .estimateTruncated(validated.estimateTruncated)
                .recommendedEngine(validated.recommendedEngine)
                .reason(validated.reason)
                .availableEngines(availableEngines())
                .build();
        return vo;
    }

    @Override
    public DataMiningExecutionVO runTask(User user, long projectCode, long id) {
        authorizeWrite(user, projectCode);
        MiningTaskPO task = requireTask(projectCode, id);
        MiningExecutionPO execution;
        try {
            execution = miningExecutionService.prepareManualExecution(projectCode, id, actor(user));
        } catch (IllegalArgumentException | IllegalStateException exception) {
            throw badRequest(exception.getMessage());
        }
        triggerExecutionWorkflow(user, projectCode, task, execution);
        MiningExecutionPO refreshed = miningExecutionDao.queryByIdAndProjectCode(execution.getId(), projectCode);
        return toExecutionVO(refreshed == null ? execution : refreshed);
    }

    @Override
    public DataMiningScheduleVO getSchedule(User user, long projectCode, long id) {
        authorizeRead(user, projectCode);
        MiningTaskPO task = requireTask(projectCode, id);
        if (task.getWorkflowDefinitionCode() == null || task.getWorkflowDefinitionCode() <= 0) {
            return null;
        }
        Schedule schedule = scheduleDao.queryByWorkflowDefinitionCode(task.getWorkflowDefinitionCode());
        return schedule == null ? null : toScheduleVO(schedule);
    }

    @Override
    public DataMiningScheduleVO saveSchedule(User user, long projectCode, long id, String schedule, boolean enabled) {
        authorizeWrite(user, projectCode);
        MiningTaskPO task = requireTask(projectCode, id);
        if (task.getStatus() != null && task.getStatus() != MiningTaskStatus.ENABLED && enabled) {
            throw badRequest("挖掘任务已停用，无法启用调度");
        }
        if (task.getWorkflowDefinitionCode() == null || task.getWorkflowDefinitionCode() <= 0) {
            throw badRequest("挖掘任务缺少执行工作流");
        }
        String expression = trimToNull(schedule);
        if (expression == null) {
            throw badRequest("调度配置不能为空");
        }
        long workflowCode = task.getWorkflowDefinitionCode();
        WorkflowDefinition workflow = workflowDefinitionDao.queryByCode(workflowCode).orElse(null);
        if (workflow == null || workflow.getProjectCode() != projectCode) {
            throw new ServiceException(Status.RESOURCE_NOT_EXIST_OR_NO_PERMISSION);
        }
        String workerGroup = StringUtils.defaultIfBlank(task.getWorkerGroup(), DEFAULT_WORKER_GROUP);
        String tenantCode = StringUtils.defaultIfBlank(task.getTenantCode(), DEFAULT_TENANT_CODE);
        Schedule existing = scheduleDao.queryByWorkflowDefinitionCode(workflowCode);
        boolean wasOnline = existing != null && ReleaseState.ONLINE == existing.getReleaseState();
        if (wasOnline) {
            schedulerService.offlineSchedulerByWorkflowCode(workflowCode);
        }
        try {
            Schedule saved;
            if (existing == null) {
                saved = schedulerService.insertSchedule(user, projectCode, workflowCode, expression,
                        WarningType.NONE, 0, FailureStrategy.END, Priority.MEDIUM, workerGroup, tenantCode, -1L);
            } else {
                saved = schedulerService.updateSchedule(user, projectCode, existing.getId(), expression,
                        WarningType.NONE, 0, FailureStrategy.END, Priority.MEDIUM, workerGroup, tenantCode, -1L);
            }
            if (enabled) {
                schedulerService.onlineSchedulerByWorkflowCode(workflowCode);
            }
            Schedule latest = scheduleDao.queryById(saved.getId());
            return toScheduleVO(latest == null ? saved : latest);
        } catch (RuntimeException exception) {
            if (wasOnline) {
                try {
                    schedulerService.onlineSchedulerByWorkflowCode(workflowCode);
                } catch (RuntimeException restoreException) {
                    exception.addSuppressed(restoreException);
                }
            }
            throw exception;
        }
    }

    @Override
    public PageInfo<DataMiningExecutionVO> listExecutions(User user, long projectCode, Long taskId,
                                                          String algorithmCode, String status, Date startTime,
                                                          Date endTime, int pageNo, int pageSize) {
        authorizeRead(user, projectCode);
        IPage<MiningExecutionPO> page = miningExecutionDao.queryPage(new Page<>(pageNo, pageSize), projectCode,
                taskId, trimToNull(algorithmCode), trimToNull(status), startTime, endTime);
        List<DataMiningExecutionVO> rows = new ArrayList<>();
        for (MiningExecutionPO execution : page.getRecords()) {
            rows.add(toExecutionVO(execution));
        }
        PageInfo<DataMiningExecutionVO> result = PageInfo.of(pageNo, pageSize);
        result.setTotalList(rows);
        result.setTotal((int) page.getTotal());
        return result;
    }

    @Override
    public DataMiningExecutionVO getExecution(User user, long projectCode, String executionNo) {
        authorizeRead(user, projectCode);
        MiningExecutionPO execution = miningExecutionDao.queryByExecutionNoAndProjectCode(executionNo, projectCode);
        if (execution == null) {
            throw new ServiceException(Status.RESOURCE_NOT_EXIST_OR_NO_PERMISSION);
        }
        return toExecutionVO(execution);
    }

    @Override
    public void cancelExecution(User user, long projectCode, String executionNo) {
        authorizeWrite(user, projectCode);
        MiningExecutionPO execution = miningExecutionDao.queryByExecutionNoAndProjectCode(executionNo, projectCode);
        if (execution == null) {
            throw new ServiceException(Status.RESOURCE_NOT_EXIST_OR_NO_PERMISSION);
        }
        if (execution.getStatus() == null || !execution.getStatus().isActive()) {
            throw badRequest("执行记录已结束，无法取消");
        }
        if (execution.getTaskInstanceId() != null) {
            taskInstanceService.stopTask(user, projectCode, execution.getTaskInstanceId());
            return;
        }
        if (execution.getWorkflowInstanceId() != null) {
            executorService.controlWorkflowInstance(user, projectCode, execution.getWorkflowInstanceId(),
                    ExecuteType.STOP);
            return;
        }
        throw badRequest("执行尚未进入可取消状态");
    }

    @Override
    public DataMiningExecutionVO rerunExecution(User user, long projectCode, String executionNo, String engineType) {
        authorizeWrite(user, projectCode);
        MiningExecutionPO source = miningExecutionDao.queryByExecutionNoAndProjectCode(executionNo, projectCode);
        if (source == null) {
            throw new ServiceException(Status.RESOURCE_NOT_EXIST_OR_NO_PERMISSION);
        }
        if (StringUtils.isNotBlank(engineType)
                && !MiningPlan.ENGINE_PYTHON.equalsIgnoreCase(engineType.trim())) {
            throw badRequest("当前仅支持 PYTHON 执行引擎");
        }
        MiningTaskPO task = requireTask(projectCode, source.getTaskId());
        MiningExecutionPO execution;
        try {
            execution = miningExecutionService.prepareManualExecution(projectCode, task.getId(), actor(user));
        } catch (IllegalArgumentException | IllegalStateException exception) {
            throw badRequest(exception.getMessage());
        }
        triggerExecutionWorkflow(user, projectCode, task, execution);
        MiningExecutionPO refreshed = miningExecutionDao.queryByIdAndProjectCode(execution.getId(), projectCode);
        return toExecutionVO(refreshed == null ? execution : refreshed);
    }

    private void triggerExecutionWorkflow(User user, long projectCode, MiningTaskPO task,
                                          MiningExecutionPO execution) {
        Map<String, String> startParams = new HashMap<>();
        startParams.put("miningExecutionNo", execution.getExecutionNo());
        Integer workflowInstanceId;
        try {
            WorkflowTriggerRequest triggerRequest = WorkflowTriggerRequest.builder()
                    .loginUser(user)
                    .projectCode(projectCode)
                    .workflowDefinitionCode(task.getWorkflowDefinitionCode())
                    .failureStrategy(FailureStrategy.END)
                    .taskDependType(TaskDependType.TASK_POST)
                    .execType(CommandType.START_PROCESS)
                    .warningType(WarningType.NONE)
                    .warningGroupId(0)
                    .workflowInstancePriority(Priority.MEDIUM)
                    .workerGroup(StringUtils.defaultIfBlank(task.getWorkerGroup(), DEFAULT_WORKER_GROUP))
                    .tenantCode(StringUtils.defaultIfBlank(task.getTenantCode(), DEFAULT_TENANT_CODE))
                    .environmentCode(-1L)
                    .startParamList(JSONUtils.toJsonString(startParams))
                    .dryRun(Flag.NO)
                    .build();
            workflowInstanceId = executorService.triggerWorkflowDefinition(triggerRequest);
            if (workflowInstanceId == null || workflowInstanceId <= 0) {
                throw new IllegalStateException("Mining workflow trigger returned no instance id");
            }
        } catch (RuntimeException exception) {
            String message = safeMessage(exception);
            miningExecutionService.markTriggerFailed(execution.getId(), projectCode, message);
            log.warn("Manual DATA_MINING run failed to trigger workflow, executionNo={}, taskId={}",
                    execution.getExecutionNo(), task.getId(), exception);
            if (exception instanceof ServiceException) {
                throw exception;
            }
            throw new ServiceException("Failed to trigger mining workflow", exception);
        }
        miningExecutionService.markWorkflowInstance(execution.getId(), projectCode, workflowInstanceId);
    }

    private WorkflowDefinition createHiddenWorkflow(User user, long projectCode, MiningTaskPO task) {
        long taskCode = CodeGenerateUtils.genCode();
        ObjectNode skeleton = JSONUtils.createObjectNode();
        skeleton.put("miningTaskId", task.getId());
        TaskDefinitionLog taskDefinition = new TaskDefinitionLog();
        taskDefinition.setCode(taskCode);
        taskDefinition.setName(task.getName());
        taskDefinition.setDescription(truncate(StringUtils.defaultString(task.getRemark(), ""), 255));
        taskDefinition.setTaskType(TASK_TYPE);
        taskDefinition.setTaskExecuteType(TaskExecuteType.BATCH);
        taskDefinition.setTaskParams(JSONUtils.toJsonString(skeleton));
        taskDefinition.setProjectCode(projectCode);
        taskDefinition.setUserId(user == null || user.getId() == null ? 0 : user.getId());
        taskDefinition.setWorkerGroup(StringUtils.defaultIfBlank(task.getWorkerGroup(), DEFAULT_WORKER_GROUP));
        taskDefinition.setEnvironmentCode(-1L);
        taskDefinition.setTaskPriority(Priority.MEDIUM);
        taskDefinition.setTimeoutFlag(TimeoutFlag.CLOSE);
        taskDefinition.setFlag(Flag.YES);
        taskDefinition.setFailRetryTimes(0);
        WorkflowTaskRelationLog relation = new WorkflowTaskRelationLog();
        relation.setPreTaskCode(0);
        relation.setPostTaskCode(taskCode);
        relation.setPostTaskVersion(Constants.VERSION_FIRST);
        relation.setName(task.getName());
        return workflowDefinitionService.createWorkflowDefinition(
                user, projectCode, "data_mining_" + taskCode,
                truncate(StringUtils.defaultString(task.getRemark(), ""), 255),
                "[]", "[]", 0,
                JSONUtils.toJsonString(java.util.Collections.singletonList(relation)),
                JSONUtils.toJsonString(java.util.Collections.singletonList(taskDefinition)),
                "{}", WorkflowExecutionTypeEnum.SERIAL_DISCARD);
    }

    private void cleanupCreatedTask(User user, long projectCode, MiningTaskPO task, RuntimeException original) {
        try {
            WorkflowDefinition workflow = workflowDefinitionDao.queryByCode(task.getWorkflowDefinitionCode())
                    .orElse(null);
            if (workflow != null) {
                if (workflow.getReleaseState() == ReleaseState.ONLINE) {
                    workflowDefinitionService.offlineWorkflowDefinition(user, projectCode,
                            task.getWorkflowDefinitionCode());
                }
                workflowDefinitionService.deleteWorkflowDefinitionByCode(user,
                        task.getWorkflowDefinitionCode());
            }
        } catch (RuntimeException exception) {
            original.addSuppressed(exception);
            log.warn("Could not clean up hidden mining workflow, taskId={}", task.getId(), exception);
        }
        try {
            miningTaskDao.deleteByIdAndProjectCode(task.getId(), projectCode);
        } catch (RuntimeException exception) {
            original.addSuppressed(exception);
            log.warn("Could not clean up mining task after online failure, taskId={}", task.getId(), exception);
        }
    }

    private ValidatedTask validateRequest(long projectCode, DataMiningTaskRequest request, boolean estimate) {
        ValidatedTask result = new ValidatedTask();
        if (request == null) {
            result.errors.add("任务配置不能为空");
            return result;
        }
        String algorithmCode = trimToNull(request.getAlgorithmCode());
        MiningAlgorithmDescriptor descriptor = MiningAlgorithmCatalog.get(algorithmCode);
        if (descriptor == null) {
            result.errors.add("不支持的算法：" + request.getAlgorithmCode());
            return result;
        }
        result.descriptor = descriptor;
        String engineType = StringUtils.defaultIfBlank(request.getEngineType(), MiningPlan.ENGINE_PYTHON)
                .trim().toUpperCase(Locale.ROOT);
        if (!MiningPlan.ENGINE_PYTHON.equals(engineType)) {
            result.errors.add("当前仅支持 PYTHON 执行引擎");
        } else if (!pythonEnabled) {
            result.errors.add("PYTHON 执行引擎未启用");
        }
        result.engineType = engineType;
        if (request.getInput() == null) {
            result.errors.add("输入配置不能为空");
        }
        if (request.getOutput() == null) {
            result.errors.add("输出配置不能为空");
        }
        if (request.getInput() == null || request.getOutput() == null) {
            return result;
        }
        DataSource inputDataSource = findDataSource(projectCode, request.getInput().getDatasourceId(), "输入",
                result.errors);
        DataSource outputDataSource = findDataSource(projectCode, request.getOutput().getDatasourceId(), "输出",
                result.errors);
        Map<String, List<String>> fieldRoles = normalizeFieldRoles(request.getInput().getFieldRoles());
        Map<String, Object> params = request.getParams() == null ? new HashMap<>() : request.getParams();
        Map<String, String> tables = resolveOutputTables(request.getOutput(), descriptor);
        try {
            result.inputConfigJson = buildInputConfigJson(request.getInput(), fieldRoles);
            result.paramsJson = objectMapper.writeValueAsString(params);
            result.outputConfigJson = buildOutputConfigJson(request.getOutput(), tables);
        } catch (Exception exception) {
            result.errors.add("任务配置序列化失败：" + safeMessage(exception));
            return result;
        }
        MiningLimits limits = limitsFor(descriptor.getCode());
        MiningInputSpec inputSpec = MiningInputSpec.builder()
                .datasourceId(request.getInput().getDatasourceId())
                .dbType(inputDataSource == null || inputDataSource.getType() == null
                        ? null
                        : inputDataSource.getType().name())
                .database(trimToNull(request.getInput().getDatabase()))
                .schema(trimToNull(request.getInput().getSchema()))
                .table(trimToNull(request.getInput().getTable()))
                .whereClause(trimToNull(request.getInput().getWhereClause()))
                .build();
        MiningOutputSpec outputSpec = MiningOutputSpec.builder()
                .datasourceId(request.getOutput().getDatasourceId())
                .dbType(outputDataSource == null || outputDataSource.getType() == null
                        ? null
                        : outputDataSource.getType().name())
                .database(trimToNull(request.getOutput().getDatabase()))
                .schema(trimToNull(request.getOutput().getSchema()))
                .tables(tables)
                .writeMode(StringUtils.defaultIfBlank(request.getOutput().getWriteMode(), "OVERWRITE"))
                .build();
        MiningPlan plan = MiningPlan.builder()
                .planVersion(MiningPlan.CURRENT_PLAN_VERSION)
                .executionNo("validate")
                .projectCode(projectCode)
                .taskName(request.getName())
                .algorithmCode(descriptor.getCode())
                .engineType(engineType)
                .params(params)
                .fieldRoles(fieldRoles)
                .input(inputSpec)
                .output(outputSpec)
                .limits(limits)
                .build();
        result.plan = plan;
        result.errors.addAll(MiningPlanValidator.validate(plan));
        if (estimate && result.errors.isEmpty() && inputDataSource != null) {
            estimateInput(plan, inputDataSource, result);
        }
        if (estimate && result.errors.isEmpty() && outputDataSource != null) {
            validateOutputTables(plan, outputDataSource, result);
        }
        return result;
    }

    private void validateOutputTables(MiningPlan plan, DataSource dataSource, ValidatedTask result) {
        String dbType = plan.getOutput().getDbType();
        DbType type;
        try {
            type = DbType.valueOf(dbType);
        } catch (Exception exception) {
            result.warnings.add("无法识别输出数据源类型，跳过输出表检查");
            return;
        }
        try (Connection connection = openConnection(dataSource, type)) {
            for (Map.Entry<String, String> entry : plan.getOutput().getTables().entrySet()) {
                if (StringUtils.isBlank(entry.getValue())) {
                    continue;
                }
                String tableRef = MiningSqlUtils.tableReference(dbType, plan.getOutput().getDatabase(),
                        plan.getOutput().getSchema(), entry.getValue());
                try (Statement statement = connection.createStatement();
                        ResultSet resultSet = statement.executeQuery("SELECT * FROM " + tableRef + " WHERE 1 = 0")) {
                    resultSet.getMetaData();
                } catch (Exception missing) {
                    if (MiningSqlUtils.supportsAutoCreate(dbType)) {
                        result.warnings.add("输出表 " + tableRef + " 不存在，运行时将自动创建");
                    } else {
                        result.errors.add("输出表 " + tableRef + " 不存在，且数据源类型 " + dbType
                                + " 不支持自动建表，请预先创建输出表并保证列兼容");
                    }
                }
            }
        } catch (Exception exception) {
            result.warnings.add("无法检查输出表是否存在：" + safeMessage(exception));
        }
    }

    private void estimateInput(MiningPlan plan, DataSource dataSource, ValidatedTask result) {
        int featureCount = 0;
        if (plan.getFieldRoles() != null && plan.getFieldRoles().get("features") != null) {
            featureCount = plan.getFieldRoles().get("features").size();
        }
        result.featureCount = featureCount;
        String dbType = plan.getInput().getDbType();
        DbType type;
        try {
            type = DbType.valueOf(dbType);
        } catch (Exception exception) {
            result.warnings.add("无法识别数据源类型，跳过数据量估算");
            return;
        }
        int maxRows = plan.getLimits() == null || plan.getLimits().getMaxRows() == null
                ? configuredMaxRows
                : plan.getLimits().getMaxRows();
        int memoryBudgetMb = plan.getLimits() == null || plan.getLimits().getMemoryBudgetMb() == null
                ? configuredMemoryBudgetMb
                : plan.getLimits().getMemoryBudgetMb();
        String sql = buildProbeSql(plan.getInput(), type, maxRows);
        long rows = 0L;
        boolean truncated = false;
        try (
                Connection connection = openConnection(dataSource, type);
                Statement statement = connection.createStatement(ResultSet.TYPE_FORWARD_ONLY,
                        ResultSet.CONCUR_READ_ONLY)) {
            statement.setQueryTimeout(8);
            statement.setMaxRows(maxRows + 1);
            try (ResultSet resultSet = statement.executeQuery(sql)) {
                while (resultSet.next()) {
                    rows++;
                    if (rows > maxRows) {
                        truncated = true;
                        break;
                    }
                }
            }
        } catch (Exception exception) {
            result.warnings.add("无法估算输入数据量：" + safeMessage(exception));
            return;
        }
        result.estimatedRows = rows;
        result.estimateTruncated = truncated;
        double estimatedMemory = Math.max(1.0, rows * Math.max(1, featureCount) * 8 * 6 / (1024.0 * 1024.0));
        result.estimatedMemoryMb = Math.round(estimatedMemory * 100.0) / 100.0;
        if (truncated) {
            result.errors.add("输入数据超过 Python 引擎上限 " + maxRows + " 行，请缩小数据范围或切换 PySpark 引擎");
            result.recommendedEngine = "SPARK";
            result.reason = "输入数据量超过 PYTHON 引擎上限，建议切换 PySpark 或限制数据范围";
        } else if (estimatedMemory > memoryBudgetMb) {
            result.errors.add("预计内存约 " + Math.round(estimatedMemory) + "MB，超过 Python 引擎预算 "
                    + memoryBudgetMb + "MB，请减少特征列/数据量或切换 PySpark 引擎");
            result.recommendedEngine = "SPARK";
            result.reason = "预计内存超过 PYTHON 引擎预算，建议切换 PySpark 或缩小数据范围";
        } else {
            result.recommendedEngine = MiningPlan.ENGINE_PYTHON;
            result.reason = "数据量在 PYTHON 引擎能力范围内";
        }
    }

    private String buildProbeSql(MiningInputSpec input, DbType dbType, int maxRows) {
        StringBuilder sql = new StringBuilder("SELECT 1 FROM ").append(MiningSqlUtils.tableReference(
                dbType.name(), input.getDatabase(), input.getSchema(), input.getTable()));
        if (StringUtils.isNotBlank(input.getWhereClause())) {
            sql.append(" WHERE (").append(input.getWhereClause().trim()).append(")");
        }
        if (dbType == DbType.ORACLE) {
            sql.append(" FETCH FIRST ").append(maxRows + 1).append(" ROWS ONLY");
        } else if (dbType == DbType.SQLSERVER) {
            // setMaxRows handles the probe bound on SQL Server
        } else {
            sql.append(" LIMIT ").append(maxRows + 1);
        }
        return sql.toString();
    }

    private Connection openConnection(DataSource dataSource, DbType dbType) throws Exception {
        BaseConnectionParam connectionParam = (BaseConnectionParam) DataSourceUtils.buildConnectionParams(
                dbType, dataSource.getConnectionParams());
        return DataSourceClientProvider.getAdHocConnection(dbType, connectionParam);
    }

    private DataSource findDataSource(long projectCode, Integer datasourceId, String label, List<String> errors) {
        if (datasourceId == null || datasourceId <= 0) {
            errors.add(label + "数据源不能为空");
            return null;
        }
        DataSource dataSource = dataSourceDao.queryById(datasourceId);
        if (dataSource == null || dataSource.getProjectCode() != projectCode) {
            errors.add(label + "数据源不存在或不属于当前项目");
            return null;
        }
        if (dataSource.getType() == null) {
            errors.add(label + "数据源类型缺失");
            return null;
        }
        return dataSource;
    }

    private Map<String, String> resolveOutputTables(DataMiningTaskRequest.Output output,
                                                    MiningAlgorithmDescriptor descriptor) {
        Map<String, String> tables = new LinkedHashMap<>();
        if (output.getTables() != null) {
            for (Map.Entry<String, String> entry : output.getTables().entrySet()) {
                if (entry.getValue() != null && StringUtils.isNotBlank(entry.getValue())) {
                    tables.put(entry.getKey(), entry.getValue().trim());
                }
            }
        }
        if (tables.isEmpty() && StringUtils.isNotBlank(output.getTable())) {
            for (MiningOutputContract contract : descriptor.getOutputs()) {
                String suffix = StringUtils.defaultString(contract.getDefaultTableSuffix());
                tables.put(contract.getDataset(), output.getTable().trim() + suffix);
            }
        }
        return tables;
    }

    private Map<String, List<String>> normalizeFieldRoles(Map<String, List<String>> roles) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        if (roles == null) {
            return result;
        }
        for (Map.Entry<String, List<String>> entry : roles.entrySet()) {
            List<String> columns = new ArrayList<>();
            if (entry.getValue() != null) {
                for (String column : entry.getValue()) {
                    if (StringUtils.isNotBlank(column)) {
                        columns.add(column.trim());
                    }
                }
            }
            result.put(entry.getKey(), columns);
        }
        return result;
    }

    private String buildInputConfigJson(DataMiningTaskRequest.Input input,
                                        Map<String, List<String>> fieldRoles) throws Exception {
        ObjectNode node = objectMapper.createObjectNode();
        if (input.getDatasourceId() != null) {
            node.put("datasourceId", input.getDatasourceId());
        }
        putText(node, "database", input.getDatabase());
        putText(node, "schema", input.getSchema());
        putText(node, "table", input.getTable());
        putText(node, "whereClause", input.getWhereClause());
        node.set("fieldRoles", objectMapper.valueToTree(fieldRoles));
        return objectMapper.writeValueAsString(node);
    }

    private String buildOutputConfigJson(DataMiningTaskRequest.Output output,
                                         Map<String, String> tables) throws Exception {
        ObjectNode node = objectMapper.createObjectNode();
        if (output.getDatasourceId() != null) {
            node.put("datasourceId", output.getDatasourceId());
        }
        putText(node, "database", output.getDatabase());
        putText(node, "schema", output.getSchema());
        node.set("tables", objectMapper.valueToTree(tables));
        putText(node, "writeMode", StringUtils.defaultIfBlank(output.getWriteMode(), "OVERWRITE"));
        return objectMapper.writeValueAsString(node);
    }

    private void validateTaskName(long projectCode, DataMiningTaskRequest request, Long excludeId) {
        if (request == null) {
            throw badRequest("任务配置不能为空");
        }
        String name = trimToNull(request.getName());
        if (name == null || name.length() > 100) {
            throw badRequest("任务名称不能为空且不能超过 100 个字符");
        }
        if (miningTaskDao.queryByName(projectCode, name, excludeId) != null) {
            throw badRequest("当前项目已存在同名挖掘任务");
        }
    }

    private DataMiningTaskVO toTaskVO(MiningTaskPO task) {
        MiningAlgorithmDescriptor descriptor = MiningAlgorithmCatalog.get(task.getAlgorithmCode());
        return DataMiningTaskVO.builder()
                .id(task.getId())
                .projectCode(task.getProjectCode())
                .name(task.getName())
                .algorithmCode(task.getAlgorithmCode())
                .algorithmName(descriptor == null ? task.getAlgorithmCode() : descriptor.getName())
                .engineType(task.getEngineType())
                .input(parseJson(task.getInputConfig(), DataMiningTaskRequest.Input.class))
                .params(parseMap(task.getParamsJson()))
                .output(parseJson(task.getOutputConfig(), DataMiningTaskRequest.Output.class))
                .workflowDefinitionCode(task.getWorkflowDefinitionCode())
                .workerGroup(task.getWorkerGroup())
                .tenantCode(task.getTenantCode())
                .status(task.getStatus() == null ? null : task.getStatus().name())
                .revision(task.getRevision())
                .lastExecutionNo(task.getLastExecutionNo())
                .lastExecutionStatus(task.getLastExecutionStatus())
                .lastRunTime(task.getLastRunTime())
                .remark(task.getRemark())
                .createdBy(task.getCreatedBy())
                .updatedBy(task.getUpdatedBy())
                .createTime(task.getCreateTime())
                .updateTime(task.getUpdateTime())
                .build();
    }

    private DataMiningScheduleVO toScheduleVO(Schedule schedule) {
        return DataMiningScheduleVO.builder()
                .id(schedule.getId())
                .workflowDefinitionCode(schedule.getWorkflowDefinitionCode())
                .crontab(schedule.getCrontab())
                .startTime(schedule.getStartTime())
                .endTime(schedule.getEndTime())
                .timezoneId(schedule.getTimezoneId())
                .missedFirePolicy(schedule.getMissedFirePolicy() == null ? null
                        : schedule.getMissedFirePolicy().name())
                .releaseState(schedule.getReleaseState() == null ? null : schedule.getReleaseState().name())
                .failureStrategy(schedule.getFailureStrategy() == null ? null : schedule.getFailureStrategy().name())
                .warningType(schedule.getWarningType() == null ? null : schedule.getWarningType().name())
                .workerGroup(schedule.getWorkerGroup())
                .tenantCode(schedule.getTenantCode())
                .environmentCode(schedule.getEnvironmentCode())
                .workflowInstancePriority(schedule.getWorkflowInstancePriority() == null ? null
                        : schedule.getWorkflowInstancePriority().name())
                .build();
    }

    private DataMiningExecutionVO toExecutionVO(MiningExecutionPO execution) {
        return DataMiningExecutionVO.builder()
                .id(execution.getId())
                .projectCode(execution.getProjectCode())
                .executionNo(execution.getExecutionNo())
                .taskId(execution.getTaskId())
                .taskName(execution.getTaskName())
                .algorithmCode(execution.getAlgorithmCode())
                .engineType(execution.getEngineType())
                .engineVersion(execution.getEngineVersion())
                .planVersion(execution.getPlanVersion())
                .triggerType(execution.getTriggerType() == null ? null : execution.getTriggerType().name())
                .status(execution.getStatus() == null ? null : execution.getStatus().name())
                .taskInstanceId(execution.getTaskInstanceId())
                .workflowInstanceId(execution.getWorkflowInstanceId())
                .inputRows(execution.getInputRows())
                .outputRows(execution.getOutputRows())
                .featureCount(execution.getFeatureCount())
                .peakMemoryMb(execution.getPeakMemoryMb())
                .durationMs(execution.getDurationMs())
                .resultSummary(parseJsonObject(execution.getResultSummaryJson()))
                .errorCode(execution.getErrorCode())
                .errorMessage(execution.getErrorMessage())
                .operatorName(execution.getOperatorName())
                .startedAt(execution.getStartedAt())
                .finishedAt(execution.getFinishedAt())
                .createTime(execution.getCreateTime())
                .updateTime(execution.getUpdateTime())
                .build();
    }

    private DataMiningAlgorithmVO toAlgorithmVO(MiningAlgorithmDescriptor descriptor) {
        return DataMiningAlgorithmVO.builder()
                .code(descriptor.getCode())
                .name(descriptor.getName())
                .category(descriptor.getCategory())
                .description(descriptor.getDescription())
                .fieldRoles(descriptor.getFieldRoles())
                .params(descriptor.getParams())
                .outputs(descriptor.getOutputs())
                .engines(availableEngines())
                .build();
    }

    private List<DataMiningEngineVO> availableEngines() {
        MiningLimits defaults = limitsFor(null);
        List<DataMiningEngineVO> engines = new ArrayList<>();
        engines.add(DataMiningEngineVO.builder()
                .engineType(MiningPlan.ENGINE_PYTHON)
                .version("1.0.0")
                .available(pythonEnabled)
                .supportedAlgorithms(MiningAlgorithmCatalog.codes())
                .maxRows(defaults.getMaxRows())
                .maxInputBytes(defaults.getMaxInputBytes())
                .memoryBudgetMb(defaults.getMemoryBudgetMb())
                .timeoutSeconds(defaults.getTimeoutSeconds())
                .constraints(Arrays.asList(
                        "单机单进程内存计算",
                        "不直连数据库：数据由 Worker 导出为 JSONL 临时文件",
                        "超过 maxRows / 内存预算 / 超时后明确失败，不自动降级或静默采样"))
                .unavailableReason(pythonEnabled ? null : "PYTHON 执行引擎未启用")
                .build());
        return engines;
    }

    private MiningLimits limitsFor(String algorithmCode) {
        int maxRows = configuredMaxRows;
        int timeout = configuredTimeoutSeconds;
        if (StringUtils.isNotBlank(algorithmCode) && environment != null) {
            Integer overrideRows = environment.getProperty(
                    "yak-ops.mining.python.algorithms." + algorithmCode.toLowerCase(Locale.ROOT) + ".max-rows",
                    Integer.class);
            if (overrideRows != null && overrideRows > 0) {
                maxRows = overrideRows;
            }
            Integer overrideTimeout = environment.getProperty(
                    "yak-ops.mining.python.algorithms." + algorithmCode.toLowerCase(Locale.ROOT)
                            + ".timeout-seconds",
                    Integer.class);
            if (overrideTimeout != null && overrideTimeout > 0) {
                timeout = overrideTimeout;
            }
        }
        return MiningLimits.builder()
                .maxRows(maxRows)
                .maxInputBytes(configuredMaxInputBytes)
                .memoryBudgetMb(configuredMemoryBudgetMb)
                .timeoutSeconds(timeout)
                .build();
    }

    private MiningTaskPO requireTask(long projectCode, long id) {
        MiningTaskPO task = miningTaskDao.queryByIdAndProjectCode(id, projectCode);
        if (task == null) {
            throw new ServiceException(Status.RESOURCE_NOT_EXIST_OR_NO_PERMISSION);
        }
        return task;
    }

    private void authorizeRead(User user, long projectCode) {
        projectService.checkProjectAndAuthThrowException(user, projectCode, null);
    }

    private void authorizeWrite(User user, long projectCode) {
        projectService.checkHasProjectWritePermissionThrowException(user, projectCode);
    }

    private <T> T parseJson(String json, Class<T> type) {
        if (StringUtils.isBlank(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json, type);
        } catch (Exception exception) {
            return null;
        }
    }

    private Map<String, Object> parseMap(String json) {
        if (StringUtils.isBlank(json)) {
            return new HashMap<>();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception exception) {
            return new HashMap<>();
        }
    }

    private Object parseJsonObject(String json) {
        if (StringUtils.isBlank(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception exception) {
            return json;
        }
    }

    private static void putText(ObjectNode node, String field, String value) {
        if (StringUtils.isNotBlank(value)) {
            node.put(field, value.trim());
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String like(String value) {
        return StringUtils.isBlank(value) ? null : "%" + value.trim().toLowerCase(Locale.ROOT) + "%";
    }

    private static String actor(User user) {
        if (user == null) {
            return "system";
        }
        return StringUtils.defaultIfBlank(user.getUserName(), String.valueOf(user.getId()));
    }

    private static String safeMessage(Throwable throwable) {
        String message = throwable == null ? null : throwable.getMessage();
        if (StringUtils.isBlank(message)) {
            return throwable == null ? "unknown error" : throwable.getClass().getSimpleName();
        }
        return message.trim().length() <= 1000 ? message.trim() : message.trim().substring(0, 1000);
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    private static ServiceException badRequest(String message) {
        return new ServiceException(Status.REQUEST_PARAMS_NOT_VALID_ERROR, message);
    }

    private static final class ValidatedTask {

        private MiningAlgorithmDescriptor descriptor;
        private String engineType = MiningPlan.ENGINE_PYTHON;
        private String inputConfigJson;
        private String paramsJson;
        private String outputConfigJson;
        private MiningPlan plan;
        private final List<String> errors = new ArrayList<>();
        private final List<String> warnings = new ArrayList<>();
        private Long estimatedRows;
        private Double estimatedMemoryMb;
        private Integer featureCount;
        private boolean estimateTruncated;
        private String recommendedEngine;
        private String reason;
    }
}
