package io.yak.ops.mining.api.support;

import io.yak.ops.mining.api.descriptor.MiningAlgorithmCatalog;
import io.yak.ops.mining.api.descriptor.MiningAlgorithmDescriptor;
import io.yak.ops.mining.api.descriptor.MiningFieldRole;
import io.yak.ops.mining.api.descriptor.MiningOutputContract;
import io.yak.ops.mining.api.descriptor.MiningParamDefinition;
import io.yak.ops.mining.api.descriptor.MiningParamOption;
import io.yak.ops.mining.api.descriptor.MiningParamType;
import io.yak.ops.mining.api.model.MiningInputSpec;
import io.yak.ops.mining.api.model.MiningLimits;
import io.yak.ops.mining.api.model.MiningOutputSpec;
import io.yak.ops.mining.api.model.MiningPlan;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Engine-neutral validation of a frozen MiningPlan, shared by API and Worker. */
public final class MiningPlanValidator {

    private static final List<String> WRITE_MODES = Arrays.asList("OVERWRITE", "APPEND");

    private MiningPlanValidator() {
    }

    public static List<String> validate(MiningPlan plan) {
        List<String> errors = new ArrayList<>();
        if (plan == null) {
            errors.add("执行计划不能为空");
            return errors;
        }
        if (plan.getPlanVersion() != null && plan.getPlanVersion() != MiningPlan.CURRENT_PLAN_VERSION) {
            errors.add("不支持的执行计划版本：" + plan.getPlanVersion());
        }
        String algorithmCode = trim(plan.getAlgorithmCode());
        MiningAlgorithmDescriptor descriptor = MiningAlgorithmCatalog.get(algorithmCode);
        if (descriptor == null) {
            errors.add("不支持的算法：" + plan.getAlgorithmCode());
            return errors;
        }
        if (trim(plan.getEngineType()) == null) {
            errors.add("执行引擎不能为空");
        }
        validateParams(descriptor, plan.getParams(), errors);
        validateFieldRoles(descriptor, plan.getFieldRoles(), errors);
        validateInput(plan.getInput(), errors);
        validateOutput(descriptor, plan.getOutput(), errors);
        validateLimits(plan.getLimits(), errors);
        return errors;
    }

    public static void requireValid(MiningPlan plan) {
        List<String> errors = validate(plan);
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(String.join("；", errors));
        }
    }

    private static void validateParams(MiningAlgorithmDescriptor descriptor, Map<String, Object> params,
                                       List<String> errors) {
        Map<String, Object> actual = params == null ? java.util.Collections.emptyMap() : params;
        Set<String> defined = new HashSet<>();
        for (MiningParamDefinition definition : descriptor.getParams()) {
            defined.add(definition.getName());
            Object value = actual.get(definition.getName());
            if (value == null) {
                if (definition.isRequired() && definition.getDefaultValue() == null) {
                    errors.add("缺少必填参数：" + definition.getName());
                }
                continue;
            }
            validateParamValue(descriptor.getCode(), definition, value, errors);
        }
        for (String key : actual.keySet()) {
            if (!defined.contains(key)) {
                errors.add("不支持的参数：" + key);
            }
        }
    }

    private static void validateParamValue(String algorithmCode, MiningParamDefinition definition, Object value,
                                           List<String> errors) {
        String name = definition.getName();
        MiningParamType type = definition.getType();
        switch (type) {
            case INTEGER:
                BigDecimal integer = toDecimal(value);
                if (integer == null || integer.stripTrailingZeros().scale() > 0) {
                    errors.add("参数 " + name + " 必须为整数");
                    return;
                }
                checkRange(algorithmCode, name, integer, definition, errors);
                break;
            case NUMBER:
                BigDecimal number = toDecimal(value);
                if (number == null) {
                    errors.add("参数 " + name + " 必须为数值");
                    return;
                }
                checkRange(algorithmCode, name, number, definition, errors);
                break;
            case BOOLEAN:
                if (!(value instanceof Boolean) && !"true".equalsIgnoreCase(String.valueOf(value))
                        && !"false".equalsIgnoreCase(String.valueOf(value))) {
                    errors.add("参数 " + name + " 必须为布尔值");
                }
                break;
            case ENUM:
                String text = String.valueOf(value).trim();
                boolean matched = false;
                if (definition.getOptions() != null) {
                    for (MiningParamOption option : definition.getOptions()) {
                        if (option.getValue() != null && option.getValue().equals(text)) {
                            matched = true;
                            break;
                        }
                    }
                }
                if (!matched) {
                    errors.add("参数 " + name + " 取值不在允许范围：" + text);
                }
                break;
            case STRING:
                if (!(value instanceof String) && !(value instanceof Number) && !(value instanceof Boolean)) {
                    errors.add("参数 " + name + " 必须为字符串");
                }
                break;
            default:
                break;
        }
    }

    private static void checkRange(String algorithmCode, String name, BigDecimal value,
                                   MiningParamDefinition definition, List<String> errors) {
        if (definition.getMin() != null && value.compareTo(new BigDecimal(definition.getMin().toString())) < 0) {
            errors.add("参数 " + name + " 不能小于 " + definition.getMin());
        }
        if (definition.getMax() != null
                && value.compareTo(new BigDecimal(definition.getMax().toString())) > 0) {
            errors.add("参数 " + name + " 不能大于 " + definition.getMax());
        }
        if (MiningAlgorithmCatalog.APRIORI.equals(algorithmCode) && "minSupport".equals(name)
                && value.compareTo(BigDecimal.ZERO) <= 0) {
            errors.add("参数 minSupport 必须大于 0");
        }
        if (MiningAlgorithmCatalog.APRIORI.equals(algorithmCode) && "minConfidence".equals(name)
                && value.compareTo(BigDecimal.ZERO) <= 0) {
            errors.add("参数 minConfidence 必须大于 0");
        }
        if (MiningAlgorithmCatalog.ISOLATION_FOREST.equals(algorithmCode) && "contamination".equals(name)
                && value.compareTo(BigDecimal.ZERO) <= 0) {
            errors.add("参数 contamination 必须大于 0");
        }
    }

    private static void validateFieldRoles(MiningAlgorithmDescriptor descriptor, Map<String, List<String>> roles,
                                           List<String> errors) {
        Map<String, List<String>> actual = roles == null ? java.util.Collections.emptyMap() : roles;
        Set<String> definedRoles = new LinkedHashSet<>();
        if (descriptor.getFieldRoles() != null) {
            for (MiningFieldRole role : descriptor.getFieldRoles()) {
                definedRoles.add(role.getName());
            }
        }
        for (String roleName : actual.keySet()) {
            if (!definedRoles.contains(roleName)) {
                errors.add("不支持的字段角色：" + roleName);
            }
        }
        for (MiningFieldRole role : descriptor.getFieldRoles()) {
            List<String> columns = actual.get(role.getName());
            List<String> cleaned = new ArrayList<>();
            if (columns != null) {
                for (String column : columns) {
                    if (trim(column) != null) {
                        cleaned.add(column.trim());
                    }
                }
            }
            if (role.isRequired() && cleaned.isEmpty()) {
                errors.add("字段角色「" + role.getLabel() + "」" + "(" + role.getName() + ") 不能为空");
            }
            if (!role.isMultiple() && cleaned.size() > 1) {
                errors.add("字段角色「" + role.getLabel() + "」只能选择一列");
            }
            Set<String> duplicates = new HashSet<>();
            for (String column : cleaned) {
                if (!duplicates.add(column)) {
                    errors.add("字段角色「" + role.getLabel() + "」存在重复列：" + column);
                }
            }
        }
        if (MiningAlgorithmCatalog.APRIORI.equals(descriptor.getCode())) {
            List<String> items = nonBlank(actual.get(MiningAlgorithmCatalog.ROLE_ITEM));
            List<String> wideItems = nonBlank(actual.get(MiningAlgorithmCatalog.ROLE_ITEMS));
            if (items.isEmpty() && wideItems.isEmpty()) {
                errors.add("Apriori 需要选择长表 item 列或宽表 items 列之一");
            } else if (!items.isEmpty() && !wideItems.isEmpty()) {
                errors.add("Apriori 的 item 与 items 字段角色只能选择一种输入模式");
            }
        }
    }

    private static void validateInput(MiningInputSpec input, List<String> errors) {
        if (input == null) {
            errors.add("输入配置不能为空");
            return;
        }
        if (input.getDatasourceId() == null || input.getDatasourceId() <= 0) {
            errors.add("输入数据源不能为空");
        }
        if (trim(input.getDbType()) == null) {
            errors.add("输入数据源类型不能为空");
        }
        if (trim(input.getTable()) == null) {
            errors.add("输入表不能为空");
        } else if (!MiningSqlUtils.isSafeIdentifier(input.getTable().trim())) {
            errors.add("输入表名包含非法字符");
        }
        if (trim(input.getDatabase()) != null && !MiningSqlUtils.isSafeIdentifier(input.getDatabase().trim())) {
            errors.add("输入库名包含非法字符");
        }
        if (trim(input.getSchema()) != null && !MiningSqlUtils.isSafeIdentifier(input.getSchema().trim())) {
            errors.add("输入模式名包含非法字符");
        }
        if (trim(input.getWhereClause()) != null && !MiningSqlUtils.isSafeWhereClause(input.getWhereClause())) {
            errors.add("过滤条件包含不安全字符");
        }
    }

    private static void validateOutput(MiningAlgorithmDescriptor descriptor, MiningOutputSpec output,
                                       List<String> errors) {
        if (output == null) {
            errors.add("输出配置不能为空");
            return;
        }
        if (output.getDatasourceId() == null || output.getDatasourceId() <= 0) {
            errors.add("输出数据源不能为空");
        }
        if (trim(output.getDbType()) == null) {
            errors.add("输出数据源类型不能为空");
        }
        if (trim(output.getDatabase()) != null && !MiningSqlUtils.isSafeIdentifier(output.getDatabase().trim())) {
            errors.add("输出库名包含非法字符");
        }
        if (trim(output.getSchema()) != null && !MiningSqlUtils.isSafeIdentifier(output.getSchema().trim())) {
            errors.add("输出模式名包含非法字符");
        }
        if (trim(output.getWriteMode()) != null
                && !WRITE_MODES.contains(output.getWriteMode().trim().toUpperCase(Locale.ROOT))) {
            errors.add("不支持的输出写入模式：" + output.getWriteMode());
        }
        Map<String, String> tables = output.getTables() == null
                ? java.util.Collections.emptyMap()
                : output.getTables();
        for (MiningOutputContract contract : descriptor.getOutputs()) {
            String table = tables.get(contract.getDataset());
            if (trim(table) == null) {
                errors.add("缺少输出数据集「" + contract.getDataset() + "」的目标表");
            } else if (!MiningSqlUtils.isSafeIdentifier(table.trim())) {
                errors.add("输出表名包含非法字符：" + table);
            }
        }
    }

    private static void validateLimits(MiningLimits limits, List<String> errors) {
        if (limits == null) {
            return;
        }
        if (limits.getMaxRows() != null && limits.getMaxRows() <= 0) {
            errors.add("maxRows 必须大于 0");
        }
        if (limits.getMaxInputBytes() != null && limits.getMaxInputBytes() <= 0) {
            errors.add("maxInputBytes 必须大于 0");
        }
        if (limits.getMemoryBudgetMb() != null && limits.getMemoryBudgetMb() <= 0) {
            errors.add("memoryBudgetMb 必须大于 0");
        }
        if (limits.getTimeoutSeconds() != null && limits.getTimeoutSeconds() <= 0) {
            errors.add("timeoutSeconds 必须大于 0");
        }
    }

    private static BigDecimal toDecimal(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof BigDecimal) {
            return (BigDecimal) value;
        }
        if (value instanceof Number) {
            try {
                return new BigDecimal(value.toString());
            } catch (NumberFormatException exception) {
                return null;
            }
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static List<String> nonBlank(List<String> values) {
        List<String> result = new ArrayList<>();
        if (values != null) {
            for (String value : values) {
                if (trim(value) != null) {
                    result.add(value.trim());
                }
            }
        }
        return result;
    }

    private static String trim(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
