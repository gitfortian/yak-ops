package io.yak.ops.common.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;

/** Task lifecycle state for a mining task definition. */
public enum MiningTaskStatus {

    ENABLED,
    DISABLED;

    @EnumValue
    private final String code = name();

    public String getCode() {
        return code;
    }
}
