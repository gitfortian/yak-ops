package io.yak.ops.api.vo.mining;

import java.util.Date;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Schedule configuration attached to a mining task's hidden workflow. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DataMiningScheduleVO {

    private Integer id;
    private Long workflowDefinitionCode;
    private String crontab;
    private Date startTime;
    private Date endTime;
    private String timezoneId;
    private String missedFirePolicy;
    private String releaseState;
    private String failureStrategy;
    private String warningType;
    private String workerGroup;
    private String tenantCode;
    private Long environmentCode;
    private String workflowInstancePriority;
}
