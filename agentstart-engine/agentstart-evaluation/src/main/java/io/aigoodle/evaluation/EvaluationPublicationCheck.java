package io.aigoodle.evaluation;

import static io.aigoodle.evaluation.EvalData.*;

import com.fasterxml.jackson.databind.JsonNode;
import io.aigoodle.agent.service.AppPublicationCheck;
import io.aigoodle.common.exception.PlatformException;
import java.time.Duration;
import org.springframework.core.env.Environment;

/** An operator opts a tenant/application into enforcement by pinning an accepted baseline. */
final class EvaluationPublicationCheck implements AppPublicationCheck {
    private final Environment environment;
    private final EvaluationService service;

    EvaluationPublicationCheck(Environment environment, EvaluationService service) {
        this.environment = environment;
        this.service = service;
    }

    @Override
    public void beforePublish(String tenantId, String appId, JsonNode draft) {
        String prefix = "spring-agent.evaluation.release." + tenantId + "." + appId + ".";
        String baseline = environment.getProperty(prefix + "baseline-id");
        if (baseline == null) return;
        int hours = environment.getProperty(prefix + "max-age-hours", Integer.class, 24);
        if (hours < 1 || hours > 8760 || baseline.isBlank() || !tenant().equals(tenantId))
            throw new PlatformException("bad_request", "评测发布策略配置错误", null);
        service.verifyRelease(appId, baseline, draft, Duration.ofHours(hours));
    }
}
