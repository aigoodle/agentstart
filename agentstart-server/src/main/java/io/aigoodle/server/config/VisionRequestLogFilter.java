package io.aigoodle.server.config;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.turbo.TurboFilter;
import ch.qos.logback.core.spi.FilterReply;
import org.slf4j.LoggerFactory;
import org.slf4j.Marker;

/** AgentScope's OpenAI client logs the fully encoded request body at DEBUG. */
@org.springframework.stereotype.Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnClass(name = "ch.qos.logback.classic.LoggerContext")
final class VisionRequestLogFilter extends TurboFilter implements AutoCloseable {
    VisionRequestLogFilter() {
        if (LoggerFactory.getILoggerFactory() instanceof LoggerContext context) {
            setContext(context);
            start();
            context.addTurboFilter(this);
        }
    }

    @Override
    public FilterReply decide(
            Marker marker, Logger logger, Level level, String format, Object[] args, Throwable error) {
        if (logger.getName().equals("io.agentscope.extensions.model.openai.OpenAIClient") && args != null) {
            for (Object arg : args) {
                if (arg instanceof String text && text.contains("data:image/")) return FilterReply.DENY;
            }
        }
        return FilterReply.NEUTRAL;
    }

    @Override
    public void close() {
        stop();
        if (getContext() instanceof LoggerContext context)
            context.getTurboFilterList().remove(this);
    }
}
