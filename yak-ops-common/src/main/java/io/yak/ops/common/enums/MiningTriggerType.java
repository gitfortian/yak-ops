package io.yak.ops.common.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;

/** How a mining execution was triggered. */
public enum MiningTriggerType {

    MANUAL,
    WORKFLOW_TASK,
    SCHEDULE;

    @EnumValue
    private final String code = name();

    public String getCode() {
        return code;
    }
}
