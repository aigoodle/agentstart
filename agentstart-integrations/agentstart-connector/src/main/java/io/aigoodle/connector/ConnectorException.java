package io.aigoodle.connector;

import io.aigoodle.common.exception.UpstreamException;

public class ConnectorException extends UpstreamException {
    public ConnectorException(String code, String message) {
        this(code, message, null);
    }

    public ConnectorException(String code, String message, Throwable cause) {
        super("connector", code, message, cause);
    }
}
