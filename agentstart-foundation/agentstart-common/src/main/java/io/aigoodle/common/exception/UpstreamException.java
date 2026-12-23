package io.aigoodle.common.exception;

/** 外部集成调用失败。保留上游错误码，统一响应由具体接入层负责。 */
public abstract class UpstreamException extends RuntimeException {
    private final String source;
    private final String code;

    protected UpstreamException(String source, String code, String message, Throwable cause) {
        super(message, cause);
        this.source = source;
        this.code = code;
    }

    public String source() {
        return source;
    }

    public String code() {
        return code;
    }
}
