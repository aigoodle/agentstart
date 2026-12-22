package io.aigoodle.server.config;

import static org.junit.jupiter.api.Assertions.*;

import ch.qos.logback.classic.*;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.aigoodle.ai.chat.*;
import io.aigoodle.ai.content.*;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class VisionRequestLogFilterTest {
    @Test
    void sdkDebugLoggingOmitsRequestsContainingImagesAndRetainsTextRequests() {
        var logger = (Logger) LoggerFactory.getLogger("io.agentscope.extensions.model.openai.OpenAIClient");
        var level = logger.getLevel();
        var additive = logger.isAdditive();
        var events = new ListAppender<ILoggingEvent>();
        events.start();
        try (var filter = new VisionRequestLogFilter()) {
            logger.setAdditive(false);
            logger.addAppender(events);
            logger.setLevel(Level.DEBUG);
            logger.debug("OpenAI streaming request to {}: {}", "api", "data:image/jpeg;base64,ABC");
            logger.debug("OpenAI streaming request to {}: {}", "api", "hello");
            assertEquals(1, events.list.size());
            assertTrue(events.list.getFirst().getFormattedMessage().contains("hello"));
        } finally {
            logger.setLevel(level);
            logger.setAdditive(additive);
            logger.detachAppender(events);
            events.stop();
        }
    }
}
