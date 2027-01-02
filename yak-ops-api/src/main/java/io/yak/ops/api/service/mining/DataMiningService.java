package io.yak.ops.api.service.mining;

import io.yak.ops.api.dto.mining.DataMiningTaskRequest;
import io.yak.ops.api.utils.PageInfo;
import io.yak.ops.api.vo.mining.DataMiningAlgorithmVO;
import io.yak.ops.api.vo.mining.DataMiningExecutionVO;
import io.yak.ops.api.vo.mining.DataMiningScheduleVO;
import io.yak.ops.api.vo.mining.DataMiningTaskVO;
import io.yak.ops.api.vo.mining.DataMiningTaskValidateVO;
import io.yak.ops.dao.entity.User;

import java.util.Date;
import java.util.List;

public interface DataMiningService {

    List<DataMiningAlgorithmVO> listAlgorithms(User user, long projectCode);

    DataMiningAlgorithmVO getAlgorithm(User user, long projectCode, String code);

    PageInfo<DataMiningTaskVO> listTasks(User user, long projectCode, String keyword, String algorithmCode,
                                         String status, int pageNo, int pageSize);

    DataMiningTaskVO getTask(User user, long projectCode, long id);

    DataMiningTaskVO createTask(User user, long projectCode, DataMiningTaskRequest request);

    DataMiningTaskVO updateTask(User user, long projectCode, long id, DataMiningTaskRequest request);

    void deleteTask(User user, long projectCode, long id);

    DataMiningTaskValidateVO validateTask(User user, long projectCode, DataMiningTaskRequest request);

    DataMiningExecutionVO runTask(User user, long projectCode, long id);

    DataMiningScheduleVO getSchedule(User user, long projectCode, long id);

    DataMiningScheduleVO saveSchedule(User user, long projectCode, long id, String schedule, boolean enabled);

    PageInfo<DataMiningExecutionVO> listExecutions(User user, long projectCode, Long taskId, String algorithmCode,
                                                   String status, Date startTime, Date endTime, int pageNo,
                                                   int pageSize);

    DataMiningExecutionVO getExecution(User user, long projectCode, String executionNo);

    void cancelExecution(User user, long projectCode, String executionNo);

    DataMiningExecutionVO rerunExecution(User user, long projectCode, String executionNo, String engineType);
}
