package io.yak.ops.dao.mapper;

import io.yak.ops.dao.entity.MiningExecutionPO;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.Date;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

public interface MiningExecutionMapper extends BaseMapper<MiningExecutionPO> {

    @Select("SELECT * FROM t_yak_ops_mining_execution "
            + "WHERE execution_no = #{executionNo} AND project_code = #{projectCode} LIMIT 1")
    MiningExecutionPO queryByExecutionNoAndProjectCode(@Param("executionNo") String executionNo,
                                                       @Param("projectCode") long projectCode);

    @Select("SELECT * FROM t_yak_ops_mining_execution "
            + "WHERE task_instance_id = #{taskInstanceId} AND project_code = #{projectCode} "
            + "ORDER BY id DESC LIMIT 1")
    MiningExecutionPO queryByTaskInstanceIdAndProjectCode(@Param("taskInstanceId") int taskInstanceId,
                                                          @Param("projectCode") long projectCode);

    @Select("SELECT * FROM t_yak_ops_mining_execution "
            + "WHERE id = #{id} AND project_code = #{projectCode} FOR UPDATE")
    MiningExecutionPO queryByIdAndProjectCodeForUpdate(@Param("id") long id,
                                                       @Param("projectCode") long projectCode);

    @Select("SELECT params_json FROM t_yak_ops_mining_execution "
            + "WHERE execution_no = #{executionNo} AND project_code = #{projectCode} LIMIT 1")
    String queryParamsJsonByExecutionNo(@Param("executionNo") String executionNo,
                                        @Param("projectCode") long projectCode);

    @Update("UPDATE t_yak_ops_mining_execution "
            + "SET workflow_instance_id = #{workflowInstanceId}, update_time = #{updateTime} "
            + "WHERE id = #{id} AND project_code = #{projectCode}")
    int updateWorkflowInstanceId(@Param("id") long id,
                                 @Param("projectCode") long projectCode,
                                 @Param("workflowInstanceId") int workflowInstanceId,
                                 @Param("updateTime") Date updateTime);

    @Update("UPDATE t_yak_ops_mining_execution "
            + "SET status = 'FAILED', finished_at = #{finishedAt}, duration_ms = #{durationMs}, "
            + "error_code = 'INTERNAL_ERROR', error_message = #{errorMessage}, update_time = #{updateTime} "
            + "WHERE id = #{id} AND project_code = #{projectCode} "
            + "AND task_instance_id IS NULL AND status IN ('PENDING', 'RUNNING')")
    int markTriggerFailed(@Param("id") long id,
                          @Param("projectCode") long projectCode,
                          @Param("finishedAt") Date finishedAt,
                          @Param("durationMs") long durationMs,
                          @Param("errorMessage") String errorMessage,
                          @Param("updateTime") Date updateTime);
}
