package io.yak.ops.common.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;

/** Persisted status for one data mining execution. */
public enum MiningExecutionStatus {

    PENDING,
    RUNNING,
    SUCCESS,
    FAILED,
    CANCELED;

    @EnumValue
    private final String code = name();

    public String getCode() {
        return code;
    }

    public boolean isActive() {
        return this == PENDING || this == RUNNING;
    }

    public boolean isTerminal() {
        return this == SUCCESS || this == FAILED || this == CANCELED;
    }

    public static MiningExecutionStatus fromCode(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        for (MiningExecutionStatus item : values()) {
            if (item.name().equalsIgnoreCase(value.trim())) {
                return item;
            }
        }
        return null;
    }
}
