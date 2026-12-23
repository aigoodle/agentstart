package io.aigoodle.channel;

import io.aigoodle.common.exception.UpstreamException;

public class ChannelException extends UpstreamException {
    public ChannelException(String code, String message) {
        this(code, message, null);
    }

    public ChannelException(String code, String message, Throwable cause) {
        super("channel", code, message, cause);
    }
}
