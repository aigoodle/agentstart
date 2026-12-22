package io.aigoodle.evaluation;

import static io.aigoodle.evaluation.EvalData.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.aigoodle.evaluation.runner.PlatformTargets;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Each trial owns its transcript. Only actual replies may enter subsequent turns. */
final class EvaluationConversation {
    private EvaluationConversation() {}

    static void validate(PlatformTargets targets, JsonNode plan, JsonNode snapshot, JsonNode input) {
        if (!input.has("turns")) return;
        require(
                Set.of("CHATFLOW", "AGENT", "OFFLINE")
                        .contains(plan.path("targetType").asText()),
                "多轮用例仅适用于 Chatflow、Agent 或离线记录");
        if (EvaluationPlan.offline(plan)) return;
        require(
                !input.at("/variables/query").isValueNode()
                        || input.path("query").equals(input.at("/variables/query")),
                "多轮用例请使用 input.query 作为最终问题");
        require(input.path("messages").size() + 2 * input.path("turns").size() <= 100, "多轮执行的历史消息总数超过 100");
        for (JsonNode query : input.path("turns")) targets.validateInput(snapshot, turn(plan, input, query.asText()));
    }

    static ObjectNode execute(
            PlatformTargets targets,
            JsonNode plan,
            JsonNode snapshot,
            JsonNode input,
            String itemId,
            Consumer<ObjectNode> checkpoint) {
        if (!input.has("turns")) return targets.execute(tenant(), snapshot, input, itemId);
        long start = System.nanoTime();
        var history = array();
        input.path("messages").forEach(history::add);
        var prior = array();
        long size = 0;
        for (int i = 0; i <= input.path("turns").size(); i++) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
            boolean last = i == input.path("turns").size();
            String text = last
                    ? input.path("query").asText()
                    : input.path("turns").get(i).asText();
            var request = turn(plan, input, text);
            request.set("messages", history.deepCopy());
            ObjectNode reply;
            try {
                reply = (ObjectNode) scrub(targets.execute(tenant(), snapshot, request, itemId));
            } catch (RuntimeException failure) {
                return stopped(prior, "第 " + (i + 1) + " 轮执行异常");
            }
            size += reply.toString().length();
            if (size > 950_000) return stopped(prior, "多轮记录过大");
            if (last) {
                for (String key : List.of("tokens", "modelCalls", "cost")) {
                    if (!reply.path(key).isNumber()) continue;
                    BigDecimal value = reply.get(key).decimalValue();
                    for (var earlier : prior) {
                        if (!earlier.path(key).isNumber()) {
                            value = null;
                            break;
                        }
                        value = value.add(earlier.get(key).decimalValue());
                    }
                    if (value == null) reply.remove(key);
                    else if (key.equals("cost")) reply.put(key, value);
                    else reply.put(key, value.longValue());
                }
                reply.put("latencyMs", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
                return reply.set("priorTurns", prior);
            }
            prior.add(reply);
            if (!Set.of("COMPLETED", "SUCCEEDED", "SUCCESS")
                            .contains(reply.path("status").asText())
                    || !reply.path("answer").isTextual()
                    || reply.get("answer").asText().isBlank()) return stopped(prior, "第 " + (i + 1) + " 轮未成功返回回答");
            history.addObject().put("role", "user").put("content", text);
            history.addObject()
                    .put("role", "assistant")
                    .put("content", reply.get("answer").asText());
            checkpoint.accept(stopped(prior.deepCopy(), "多轮执行超时"));
        }
        throw new IllegalStateException();
    }

    private static ObjectNode stopped(JsonNode prior, String message) {
        return object().put("status", "INTERRUPTED").put("turnError", message).set("priorTurns", prior);
    }

    private static ObjectNode turn(JsonNode plan, JsonNode input, String text) {
        ObjectNode request = (ObjectNode) input.deepCopy();
        request.remove("turns");
        request.put("query", text);
        if (request.path("variables").has("query"))
            request.withObject("/variables").put("query", text);
        plan.path("inputMap").fields().forEachRemaining(mapping -> {
            if ("query".equals(mapping.getValue().asText()))
                request.withObject("/variables").put(mapping.getKey(), text);
        });
        return request;
    }
}
