package io.yak.ops.api.audit.operator.impl;

import io.yak.ops.api.audit.operator.BaseAuditOperator;
import io.yak.ops.dao.entity.MiningTaskPO;
import io.yak.ops.dao.repository.mining.MiningTaskDao;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Resolves data mining task audit identities to task names. */
@Service
public class DataMiningTaskAuditOperatorImpl extends BaseAuditOperator {

    @Autowired
    private MiningTaskDao miningTaskDao;

    @Override
    protected String getObjectNameFromIdentity(Object identity) {
        Long taskId = toLong(identity);
        if (taskId == -1L) {
            return "";
        }
        MiningTaskPO task = miningTaskDao.queryById(taskId);
        return task == null ? "" : task.getName();
    }
}
