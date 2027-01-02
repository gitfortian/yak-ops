package io.yak.ops.mining.api.error;

public enum MiningErrorCode {

    INVALID_PLAN("任务参数无效"),
    PYTHON_ENV_ERROR("Python 运行环境不可用"),
    INPUT_EXPORT_FAILED("输入数据导出失败"),
    RESOURCE_ROWS_LIMIT("输入行数超过限制"),
    RESOURCE_INPUT_BYTES("输入数据大小超过限制"),
    RESOURCE_CARDINALITY("特征/项集规模超过限制"),
    RESOURCE_MEMORY("Python 进程内存超出限制"),
    TIMEOUT("任务执行超时"),
    ALGORITHM_FAILED("算法执行失败"),
    OUTPUT_WRITE_FAILED("结果写入失败"),
    CANCELED("任务已取消"),
    INTERNAL_ERROR("内部错误");

    private final String defaultMessage;

    MiningErrorCode(String defaultMessage) {
        this.defaultMessage = defaultMessage;
    }

    public String getDefaultMessage() {
        return defaultMessage;
    }
}
