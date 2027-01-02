package io.yak.ops.api.audit.operator.impl;

import io.yak.ops.api.audit.enums.AuditType;
import io.yak.ops.api.audit.operator.BaseAuditOperator;
import io.yak.ops.dao.entity.AuditLog;
import io.yak.ops.dao.entity.MiningExecutionPO;
import io.yak.ops.dao.repository.mining.MiningExecutionDao;

import java.util.List;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Records mining execution audits by execution number while resolving the task identity. */
@Service
public class DataMiningExecutionAuditOperatorImpl extends BaseAuditOperator {

    @Autowired
    private MiningExecutionDao miningExecutionDao;

    @Override
    public void setRequestParam(AuditType auditType, List<AuditLog> auditLogList, Map<String, Object> paramsMap) {
        Object executionNoValue = paramsMap.get("executionNo");
        if (executionNoValue == null || auditLogList.isEmpty()) {
            return;
        }
        String executionNo = String.valueOf(executionNoValue);
        AuditLog auditLog = auditLogList.get(0);
        auditLog.setModelName(executionNo);
        Long projectCode = toLong(paramsMap.get("projectCode"));
        if (projectCode == -1L) {
            return;
        }
        MiningExecutionPO execution = miningExecutionDao.queryByExecutionNoAndProjectCode(executionNo, projectCode);
        if (execution == null) {
            return;
        }
        if (execution.getTaskId() != null) {
            auditLog.setModelId(execution.getTaskId());
        }
        String taskName = StringUtils.defaultIfBlank(execution.getTaskName(), auditType.getAuditModelType().getName());
        auditLog.setModelName(taskName + " [" + executionNo + "]");
    }
}
