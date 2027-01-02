package io.yak.ops.mining.api.error;

public class MiningException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final MiningErrorCode errorCode;

    public MiningException(MiningErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public MiningException(MiningErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public MiningErrorCode getErrorCode() {
        return errorCode;
    }
}
