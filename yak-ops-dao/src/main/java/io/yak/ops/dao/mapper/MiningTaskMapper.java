package io.yak.ops.dao.mapper;

import io.yak.ops.dao.entity.MiningTaskPO;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.Date;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

public interface MiningTaskMapper extends BaseMapper<MiningTaskPO> {

    @Select("SELECT * FROM t_yak_ops_mining_task WHERE id = #{id} AND project_code = #{projectCode} FOR UPDATE")
    MiningTaskPO queryByIdAndProjectCodeForUpdate(@Param("id") long id, @Param("projectCode") long projectCode);

    @Update("UPDATE t_yak_ops_mining_task "
            + "SET last_execution_no = #{executionNo}, last_execution_status = #{status}, "
            + "last_run_time = #{runTime}, update_time = #{updateTime} "
            + "WHERE id = #{id} AND project_code = #{projectCode} "
            + "AND (last_run_time IS NULL OR last_run_time <= #{runTime})")
    int updateLastExecution(@Param("id") long id,
                            @Param("projectCode") long projectCode,
                            @Param("executionNo") String executionNo,
                            @Param("status") String status,
                            @Param("runTime") Date runTime,
                            @Param("updateTime") Date updateTime);
}
