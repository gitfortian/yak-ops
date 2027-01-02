package io.yak.ops.service.mining.impl;

import io.yak.ops.common.enums.MiningExecutionStatus;
import io.yak.ops.common.enums.MiningTriggerType;
import io.yak.ops.common.service.BaseServiceImpl;
import io.yak.ops.dao.entity.DataSource;
import io.yak.ops.dao.entity.MiningExecutionPO;
import io.yak.ops.dao.entity.MiningTaskPO;
import io.yak.ops.dao.repository.DataSourceDao;
import io.yak.ops.dao.repository.mining.MiningExecutionDao;
import io.yak.ops.dao.repository.mining.MiningTaskDao;
import io.yak.ops.mining.api.descriptor.MiningAlgorithmCatalog;
import io.yak.ops.mining.api.descriptor.MiningAlgorithmDescriptor;
import io.yak.ops.mining.api.model.MiningInputSpec;
import io.yak.ops.mining.api.model.MiningLimits;
import io.yak.ops.mining.api.model.MiningOutputSpec;
import io.yak.ops.mining.api.model.MiningPlan;
import io.yak.ops.mining.api.support.MiningPlanValidator;
import io.yak.ops.service.mining.DataMiningExecutionService;

import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class DataMiningExecutionServiceImpl extends BaseServiceImpl implements DataMiningExecutionService {

    private final MiningTaskDao miningTaskDao;
    private final MiningExecutionDao miningExecutionDao;
    private final DataSourceDao dataSourceDao;
    private final Environment environment;

    @Value("${yak-ops.mining.python.max-rows:100000}")
    private int defaultMaxRows = 100000;
    @Value("${yak-ops.mining.python.max-input-bytes:268435456}")
    private long defaultMaxInputBytes = 268435456L;
    @Value("${yak-ops.mining.python.memory-budget-mb:512}")
    private int defaultMemoryBudgetMb = 512;
    @Value("${yak-ops.mining.python.default-timeout-seconds:600}")
    private int defaultTimeoutSeconds = 600;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MiningExecutionPO prepareManualExecution(long projectCode, long taskId, String operatorName) {
        MiningTaskPO task = miningTaskDao.queryByIdAndProjectCodeForUpdate(taskId, projectCode);
        if (task == null) {
            throw new IllegalArgumentException("挖掘任务不存在");
        }
        requireEnabled(task);
        if (miningExecutionDao.existsActiveByTaskId(projectCode, taskId)) {
            throw new IllegalStateException("该挖掘任务已有运行中的执行记录");
        }
        return createExecution(task, projectCode, MiningTriggerType.MANUAL, null, null, null, null,
                operatorName, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MiningExecutionPO prepareWorkflowTaskExecution(long projectCode, long taskId,
                                                          long workflowDefinitionCode, long taskCode,
                                                          Integer workflowInstanceId, Integer taskInstanceId,
                                                          Date scheduleTime, String operatorName,
                                                          MiningTriggerType triggerType) {
        MiningTaskPO task = miningTaskDao.queryByIdAndProjectCodeForUpdate(taskId, projectCode);
        if (task == null) {
            throw new IllegalArgumentException("挖掘任务不存在");
        }
        requireEnabled(task);
        if (taskInstanceId != null) {
            MiningExecutionPO existing = miningExecutionDao.queryByTaskInstanceIdAndProjectCode(
                    taskInstanceId, projectCode);
            if (existing != null && existing.getStatus() != null && existing.getStatus().isActive()) {
                return existing;
            }
        }
        MiningTriggerType effectiveTrigger = triggerType == null ? MiningTriggerType.WORKFLOW_TASK : triggerType;
        return createExecution(task, projectCode, effectiveTrigger, workflowDefinitionCode,
                taskCode, workflowInstanceId, taskInstanceId, operatorName, scheduleTime);
    }

    @Override
    public void markWorkflowInstance(long executionId, long projectCode, int workflowInstanceId) {
        miningExecutionDao.updateWorkflowInstanceId(executionId, projectCode, workflowInstanceId, new Date());
    }

    @Override
    public void markTriggerFailed(long executionId, long projectCode, String errorMessage) {
        Date now = new Date();
        MiningExecutionPO execution = miningExecutionDao.queryByIdAndProjectCode(executionId, projectCode);
        long duration = execution == null || execution.getCreateTime() == null ? 0L
                : Math.max(0L, now.getTime() - execution.getCreateTime().getTime());
        String message = StringUtils.isBlank(errorMessage) ? "Failed to trigger mining workflow"
                : truncate(errorMessage.trim(), 1000);
        miningExecutionDao.markTriggerFailed(executionId, projectCode, now, duration, message, now);
    }

    @Override
    public String queryTaskParamsJsonByExecutionNo(String executionNo, long projectCode) {
        return miningExecutionDao.queryParamsJsonByExecutionNo(executionNo, projectCode);
    }

    private MiningExecutionPO createExecution(MiningTaskPO task, long projectCode, MiningTriggerType triggerType,
                                              Long workflowDefinitionCode, Long taskCode,
                                              Integer workflowInstanceId, Integer taskInstanceId,
                                              String operatorName, Date scheduleTime) {
        if (task.getWorkflowDefinitionCode() == null || task.getWorkflowDefinitionCode() <= 0) {
            throw new IllegalStateException("挖掘任务缺少执行工作流");
        }
        Date now = new Date();
        String executionNo = generateExecutionNo();
        MiningPlan plan = buildPlan(task, projectCode, executionNo);
        List<String> errors = MiningPlanValidator.validate(plan);
        if (!errors.isEmpty()) {
            throw new IllegalStateException("挖掘任务配置无效：" + String.join("；", errors));
        }
        String snapshot = buildSnapshot(task, plan);

        MiningExecutionPO execution = new MiningExecutionPO();
        execution.setProjectCode(projectCode);
        execution.setExecutionNo(executionNo);
        execution.setTaskId(task.getId());
        execution.setTaskName(task.getName());
        execution.setAlgorithmCode(task.getAlgorithmCode());
        execution.setEngineType(plan.getEngineType());
        execution.setPlanVersion(plan.getPlanVersion());
        execution.setTriggerType(triggerType);
        execution.setStatus(MiningExecutionStatus.PENDING);
        execution.setTaskInstanceId(taskInstanceId);
        execution.setWorkflowInstanceId(workflowInstanceId);
        execution.setParamsJson(snapshot);
        execution.setOperatorName(StringUtils.isBlank(operatorName) ? "system" : truncate(operatorName.trim(), 128));
        execution.setCreateTime(now);
        execution.setUpdateTime(now);
        miningExecutionDao.insert(execution);
        return execution;
    }

    private MiningPlan buildPlan(MiningTaskPO task, long projectCode, String executionNo) {
        String algorithmCode = task.getAlgorithmCode() == null ? null
                : task.getAlgorithmCode().trim().toUpperCase();
        MiningAlgorithmDescriptor descriptor = MiningAlgorithmCatalog.get(algorithmCode);
        if (descriptor == null) {
            throw new IllegalStateException("不支持的算法：" + task.getAlgorithmCode());
        }
        JsonNode inputNode = parseObject(task.getInputConfig(), "输入配置");
        JsonNode outputNode = parseObject(task.getOutputConfig(), "输出配置");
        Map<String, Object> params = parseParams(task.getParamsJson());
        Map<String, List<String>> fieldRoles = parseFieldRoles(inputNode);
        Integer inputDatasourceId = intValue(inputNode, "datasourceId");
        Integer outputDatasourceId = intValue(outputNode, "datasourceId");
        DataSource inputDataSource = requireDataSource(projectCode, inputDatasourceId, "输入");
        DataSource outputDataSource = requireDataSource(projectCode, outputDatasourceId, "输出");
        MiningInputSpec input = MiningInputSpec.builder()
                .datasourceId(inputDatasourceId)
                .dbType(inputDataSource.getType() == null ? null : inputDataSource.getType().name())
                .database(text(inputNode, "database"))
                .schema(text(inputNode, "schema"))
                .table(text(inputNode, "table"))
                .whereClause(text(inputNode, "whereClause"))
                .build();
        Map<String, String> tables = parseOutputTables(outputNode, descriptor, text(outputNode, "table"));
        MiningOutputSpec output = MiningOutputSpec.builder()
                .datasourceId(outputDatasourceId)
                .dbType(outputDataSource.getType() == null ? null : outputDataSource.getType().name())
                .database(text(outputNode, "database"))
                .schema(text(outputNode, "schema"))
                .tables(tables)
                .writeMode(StringUtils.defaultIfBlank(text(outputNode, "writeMode"), "OVERWRITE"))
                .build();
        String engineType = StringUtils.defaultIfBlank(task.getEngineType(),
                MiningPlan.ENGINE_PYTHON).trim().toUpperCase();
        String normalizedAlgorithm = descriptor.getCode();
        MiningLimits limits = MiningLimits.builder()
                .maxRows(algorithmInt(normalizedAlgorithm, "max-rows", defaultMaxRows))
                .maxInputBytes(defaultMaxInputBytes)
                .memoryBudgetMb(defaultMemoryBudgetMb)
                .timeoutSeconds(algorithmInt(normalizedAlgorithm, "timeout-seconds", defaultTimeoutSeconds))
                .build();
        return MiningPlan.builder()
                .planVersion(MiningPlan.CURRENT_PLAN_VERSION)
                .executionNo(executionNo)
                .projectCode(projectCode)
                .taskId(task.getId())
                .taskName(task.getName())
                .algorithmCode(normalizedAlgorithm)
                .engineType(engineType)
                .params(params)
                .fieldRoles(fieldRoles)
                .input(input)
                .output(output)
                .limits(limits)
                .build();
    }

    private String buildSnapshot(MiningTaskPO task, MiningPlan plan) {
        try {
            ObjectNode root = objectMapper.createObjectNode();
            root.put("miningTaskId", task.getId());
            root.set("plan", objectMapper.valueToTree(plan));
            return objectMapper.writeValueAsString(root);
        } catch (Exception exception) {
            throw new IllegalStateException("构建挖掘任务快照失败：" + exception.getMessage(), exception);
        }
    }

    private JsonNode parseObject(String json, String label) {
        if (StringUtils.isBlank(json)) {
            throw new IllegalStateException(label + "不能为空");
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            if (node == null || !node.isObject()) {
                throw new IllegalStateException(label + "格式无效");
            }
            return node;
        } catch (IllegalStateException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalStateException(label + "格式无效：" + exception.getMessage(), exception);
        }
    }

    private Map<String, Object> parseParams(String json) {
        if (StringUtils.isBlank(json)) {
            return new HashMap<>();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception exception) {
            throw new IllegalStateException("算法参数格式无效：" + exception.getMessage(), exception);
        }
    }

    private Map<String, List<String>> parseFieldRoles(JsonNode inputNode) {
        Map<String, List<String>> roles = new HashMap<>();
        JsonNode rolesNode = inputNode.get("fieldRoles");
        if (rolesNode == null || !rolesNode.isObject()) {
            return roles;
        }
        java.util.Iterator<Map.Entry<String, JsonNode>> fields = rolesNode.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            List<String> columns = new ArrayList<>();
            if (entry.getValue() != null && entry.getValue().isArray()) {
                for (JsonNode column : entry.getValue()) {
                    if (column != null && !column.isNull()) {
                        columns.add(column.asText());
                    }
                }
            }
            roles.put(entry.getKey(), columns);
        }
        return roles;
    }

    private Map<String, String> parseOutputTables(JsonNode outputNode, MiningAlgorithmDescriptor descriptor,
                                                  String legacyTable) {
        Map<String, String> tables = new HashMap<>();
        JsonNode tablesNode = outputNode.get("tables");
        if (tablesNode != null && tablesNode.isObject()) {
            java.util.Iterator<Map.Entry<String, JsonNode>> fields = tablesNode.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                if (entry.getValue() != null && !entry.getValue().isNull()) {
                    tables.put(entry.getKey(), entry.getValue().asText());
                }
            }
        }
        if (tables.isEmpty() && StringUtils.isNotBlank(legacyTable)) {
            for (io.yak.ops.mining.api.descriptor.MiningOutputContract contract : descriptor.getOutputs()) {
                String suffix = StringUtils.defaultString(contract.getDefaultTableSuffix());
                tables.put(contract.getDataset(), legacyTable.trim() + suffix);
            }
        }
        return tables;
    }

    private DataSource requireDataSource(long projectCode, Integer datasourceId, String label) {
        if (datasourceId == null || datasourceId <= 0) {
            throw new IllegalStateException(label + "数据源不能为空");
        }
        DataSource dataSource = dataSourceDao.queryById(datasourceId);
        if (dataSource == null || dataSource.getProjectCode() != projectCode) {
            throw new IllegalStateException(label + "数据源不存在或不属于当前项目");
        }
        if (dataSource.getType() == null) {
            throw new IllegalStateException(label + "数据源类型缺失");
        }
        return dataSource;
    }

    private void requireEnabled(MiningTaskPO task) {
        if (task.getStatus() != null && task.getStatus() != io.yak.ops.common.enums.MiningTaskStatus.ENABLED) {
            throw new IllegalStateException("挖掘任务已停用");
        }
    }

    private int algorithmInt(String algorithmCode, String key, int fallback) {
        String property = "yak-ops.mining.python.algorithms." + algorithmCode.toLowerCase() + "." + key;
        try {
            Integer value = environment == null ? null : environment.getProperty(property, Integer.class);
            return value == null || value <= 0 ? fallback : value;
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static Integer intValue(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (value.isNumber()) {
            return value.asInt();
        }
        String text = value.asText();
        if (StringUtils.isBlank(text)) {
            return null;
        }
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        String text = value.asText();
        return StringUtils.isBlank(text) ? null : text.trim();
    }

    private static String generateExecutionNo() {
        return "mn" + System.currentTimeMillis() + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
