package io.aigoodle.evaluation;

import static io.aigoodle.evaluation.EvalData.*;
import static io.aigoodle.evaluation.EvaluationPlan.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.evaluation.EvaluationStore.Run;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;

/** Management API. Every path re-authorizes the current actor, including history and derived runs. */
public final class EvaluationService implements AutoCloseable {
    private final EvaluationStore store;
    private final EvaluationPlan plans;
    private final EvaluationWorker worker;

    EvaluationService(EvaluationStore store, EvaluationPlan plans, int parallelism) {
        this.store = store;
        this.plans = plans;
        this.worker = new EvaluationWorker(plans, store, parallelism);
    }

    private Run authorize(Run run) {
        if (!offline(run.plan())) plans.targets.checkAccess(tenant(), run.plan());
        return run;
    }

    public JsonNode contract(JsonNode plan) {
        actor();
        checkInput(plan);
        return plans.targets.contract(plans.snapshot(plan));
    }

    private void checkBaseline(JsonNode plan) {
        if (!plan.hasNonNull("baselineId")) return;
        var baseline = authorize(store.find(plan.path("baselineId").asText()));
        require("COMPLETED".equals(baseline.status()), "基线实验尚未完成");
        comparable(baseline.plan(), plan);
    }

    public ObjectNode validate(ObjectNode body) {
        var prepared = plans.prepare(body);
        checkBaseline(prepared.plan());
        return plans.preview(prepared);
    }

    public ObjectNode run(ObjectNode body) {
        String requestId = required(body, "requestId", 128), digest = required(body, "planHash", 64);
        Run existing = store.byRequest(requestId);
        if (existing != null) return duplicate(existing, digest);
        var prepared = plans.prepare(body);
        require(prepared.hash().equals(digest), "评测计划已变化，请重新预检");
        checkBaseline(prepared.plan());
        return enqueue(prepared, "EXECUTE", requestId, null, List.of());
    }

    private ObjectNode duplicate(Run existing, String hash) {
        require(existing.planHash().equals(hash), "该请求标识已用于另一组参数");
        return authorize(existing).view();
    }

    private ObjectNode enqueue(
            Prepared prepared, String operation, String requestId, String parent, List<JsonNode> sources) {
        String runId = id();
        List<EvaluationStore.Work> work;
        try {
            work = store.create(runId, requestId, prepared, operation, parent, sources);
        } catch (DuplicateKeyException conflict) {
            var existing = store.byRequest(requestId);
            if (existing != null) return duplicate(existing, prepared.hash());
            throw conflict;
        }
        worker.run(runId, prepared, work, operation);
        return store.find(runId).view();
    }

    public List<ObjectNode> list() {
        store.expire();
        var runs = new ArrayList<ObjectNode>();
        for (Run run : store.list()) {
            try {
                runs.add(authorize(run).view());
            } catch (PlatformException | SecurityException | IllegalArgumentException inaccessible) {
                // A deleted or unshared target cannot leak its previous results.
            }
        }
        return runs;
    }

    public ObjectNode get(String runId) {
        store.expire();
        Run run = authorize(store.find(runId));
        var view = run.view();
        if (run.summary().isEmpty() && !run.active()) {
            var summary = plans.scoring.summarize(store.items(run), run.plan());
            summary.put("recommendation", "REVIEW");
            view.set("summary", summary);
        }
        return view;
    }

    public List<JsonNode> items(String runId) {
        return store.items(authorize(store.find(runId)));
    }

    public JsonNode item(String runId, String itemId) {
        return locate(items(runId), itemId);
    }

    private static JsonNode locate(List<JsonNode> rows, String itemId) {
        return rows.stream()
                .filter(row -> itemId.equals(row.path("id").asText()))
                .findFirst()
                .orElseThrow(EvalData::missing);
    }

    public ObjectNode cancel(String runId) {
        authorize(store.find(runId));
        worker.cancel(runId);
        return get(runId);
    }

    public ObjectNode derive(String runId, boolean retry, ObjectNode request) {
        checkInput(request);
        Run source = authorize(store.find(runId));
        require(!source.active(), "实验仍在运行");
        String op = retry ? "RETRY" : "RESCORE";
        var plan = source.plan().deepCopy();
        if (offline(plan)) plan.set("observations", store.replay(runId));
        var original = store.items(source);
        if (retry) {
            require(
                    original.stream()
                            .anyMatch(item -> "ERROR".equals(item.path("status").asText())),
                    "没有技术错误需要重试");
            require(!"CANCELLED".equals(source.status()), "已取消的实验请重新预检");
        } else {
            require(!Set.of("FAILED", "CANCELLED").contains(source.status()), "中断或已失效的实验不能用于重评");
            for (String key : List.of("rules", "judge")) {
                if (request.hasNonNull(key)) plan.set(key, request.get(key));
                else if (request.has(key)) plan.remove(key);
            }
            plans.validateSettings(plan);
            if (!Objects.equals(plan.get("rules"), source.plan().get("rules"))
                    || !Objects.equals(plan.get("judge"), source.plan().get("judge"))
                    || !Objects.equals(plan.get("judgeHash"), source.plan().get("judgeHash")))
                plan.remove("baselineId");
            require(
                    !plan.hasNonNull("judge")
                            || source.planned() <= plan.path("maxCalls").asInt(),
                    "裁判调用超出预算");
        }
        var snapshot = retry ? plans.snapshot(plan) : object();
        if (retry) {
            require(hash(snapshot).equals(source.targetHash()), "目标发生变化，请重新预检");
            require(plan.path("judgeHash").asText().equals(plans.judge.fingerprint(plan.get("judge"))), "裁判发生变化，请重新预检");
            int calls = original.stream()
                    .filter(row -> "ERROR".equals(row.path("status").asText()))
                    .mapToInt(row -> (offline(plan)
                                    ? 0
                                    : 1 + row.at("/testCase/input/turns").size())
                            + (plan.hasNonNull("judge") ? 1 : 0))
                    .sum();
            require(calls <= plan.path("maxCalls").asInt(), "重试调用超出预算，请重新预检");
        }
        String requestId = request.hasNonNull("requestId") ? required(request, "requestId", 128) : id();
        var cases = original.stream()
                .filter(i -> i.path("repeatNo").asInt() == 1)
                .map(i -> i.get("testCase"))
                .toList();
        String digest = hash(object().put("source", runId).put("operation", op).set("plan", plan));
        var prepared = new Prepared(plan, snapshot, cases, digest, source.targetHash(), 0);
        return enqueue(prepared, op, requestId, runId, original);
    }

    public ObjectNode compare(String runId, String baselineId) {
        require(!runId.equals(baselineId), "请选择不同的基线和候选实验");
        Run left = authorize(store.find(baselineId)), right = authorize(store.find(runId));
        require(!left.active() && !right.active(), "请等待实验完成");
        comparable(left.plan(), right.plan());
        ObjectNode result = plans.scoring.compare(store.items(left), store.items(right), right.plan());
        if (left.baselineBy() == null || !"COMPLETED".equals(left.status()) || !"COMPLETED".equals(right.status())) {
            result.put("exploratory", true);
            if (!"BLOCK".equals(result.path("recommendation").asText())) result.put("recommendation", "REVIEW");
            result.withArray("reasons").add("基线尚未确认或实验未完整结束，仅供探索对比");
        }
        return result;
    }

    public ObjectNode accept(String runId) {
        store.tx.executeWithoutResult(t -> {
            Run run = authorize(store.find(runId, true));
            require(
                    "COMPLETED".equals(run.status())
                            && run.summary().path("judged").asInt() == run.planned(),
                    "仅可选择已完整判定的实验作为基线");
            require(run.summary().path("criticalFailures").asInt() == 0, "存在关键失败，无法接受为基线");
            store.accept(runId);
        });
        return get(runId);
    }

    public JsonNode review(String itemId, JsonNode request) {
        checkInput(request);
        String decision = required(request, "decision", 16), reason = required(request, "reason", 2000);
        require(Set.of("PASS", "FAIL").contains(decision), "请选择复核结论");
        return store.tx.execute(t -> {
            Run run = authorize(store.find(store.runFor(itemId), true));
            require(
                    Set.of("COMPLETED", "PARTIAL").contains(run.status()) && run.baselineBy() == null,
                    "已接受的基线或未完成的实验不可复核");
            var row = locate(store.items(run), itemId);
            require("COMPLETED".equals(row.path("status").asText()), "技术错误须先解决后重试");
            require(!"PASS".equals(decision) || !row.at("/score/critical").asBoolean(), "关键失败不可直接改判为通过");
            if ("PASS".equals(decision)) {
                for (var check : row.at("/score/checks")) {
                    require(
                            !Set.of("forbiddenTools", "forbiddenNodeKeys")
                                            .contains(check.path("rule").asText())
                                    || check.path("passed").asBoolean(false),
                            "禁止动作缺少通过证据，不能人工放行");
                }
            }
            store.review(itemId, row.path("reviews").size() + 1, decision, reason);
            var updated = store.items(run);
            store.finish(run.id(), run.status(), plans.scoring.summarize(updated, run.plan()), run.error());
            return locate(updated, itemId);
        });
    }

    void verifyRelease(String appId, String baselineId, JsonNode draft, java.time.Duration maxAge) {
        Run baseline = authorize(store.find(baselineId));
        require(
                baseline.baselineBy() != null
                        && baseline.operation().equals("EXECUTE")
                        && baseline.summary().path("succeeded").asInt() == baseline.planned()
                        && appId.equals(baseline.plan().path("appId").asText())
                        && Set.of("WORKFLOW", "CHATFLOW", "AGENT")
                                .contains(baseline.plan().path("targetType").asText()),
                "发布策略须绑定本应用已确认的真实执行基线");
        Run candidate = store.list().stream()
                .filter(r -> baselineId.equals(r.plan().path("baselineId").asText())
                        && appId.equals(r.plan().path("appId").asText())
                        && "draft".equals(r.plan().path("targetVersionId").asText("draft"))
                        && r.operation().equals("EXECUTE"))
                .findFirst()
                .orElseThrow(() -> new PlatformException("bad_request", "请先针对该基线完成草稿评测", null));
        require(
                "COMPLETED".equals(candidate.status())
                        && System.currentTimeMillis() - candidate.created() <= maxAge.toMillis(),
                "最新草稿评测已过期或未完成");
        var snapshot = plans.snapshot(candidate.plan());
        require(
                candidate.targetHash().equals(hash(snapshot))
                        && hash(draft).equals(hash(snapshot.path(snapshot.has("graph") ? "graph" : "sourceDefinition")))
                        && candidate
                                .plan()
                                .path("judgeHash")
                                .asText()
                                .equals(plans.judge.fingerprint(candidate.plan().get("judge"))),
                "待发布配置与评测快照不一致，请重新评测");
        require(
                "PASS"
                        .equals(compare(candidate.id(), baselineId)
                                .path("recommendation")
                                .asText()),
                "草稿未通过评测发布策略");
    }

    @Override
    public void close() {
        worker.close();
    }
}
