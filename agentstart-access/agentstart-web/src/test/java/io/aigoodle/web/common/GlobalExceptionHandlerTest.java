package io.aigoodle.web.common;

import static org.assertj.core.api.Assertions.assertThat;

import io.aigoodle.common.exception.PlatformException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class GlobalExceptionHandlerTest {
    @Test
    void upstreamModulesRetainTheirPublicErrorCodes() {
        var errors = new GlobalExceptionHandler();
        var channel = errors.handleUpstream(new io.aigoodle.channel.ChannelException("offline", "down"));
        var connector = errors.handleUpstream(new io.aigoodle.connector.ConnectorException("timeout", "slow"));
        assertThat(channel.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(channel.getBody().getDetails()).containsEntry("channelCode", "offline");
        assertThat(connector.getBody().getDetails()).containsEntry("connectorCode", "timeout");
    }

    @Test
    void servletParameterFailureRemainsABadRequest() {
        var advice = new ServletInputExceptionHandler(new GlobalExceptionHandler());
        var error = new org.springframework.web.bind.MissingServletRequestParameterException("query", "String");
        var response = advice.missingParameter(error);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getCode()).isEqualTo("bad_request");
        assertThat(response.getBody().getTraceId()).isNotBlank();
    }

    @Test
    void concurrentRunClaimIsAConflictWithAStableMachineCode() {
        var response = new GlobalExceptionHandler()
                .handleAgent(new PlatformException("run_concurrent_update", "another operator resumed this run", null));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCode()).isEqualTo("run_concurrent_update");
        assertThat(response.getBody().getMessage()).contains("another operator");
    }
}
