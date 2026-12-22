package io.aigoodle.evaluation;

import static io.aigoodle.evaluation.EvalData.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Bounded target invocations and separate coordinators so timeout or cancellation can fence a late result. */
final class EvaluationWorker implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(EvaluationWorker.class);
    private final EvaluationPlan plans;
    private final EvaluationStore store;
    private final ThreadPoolExecutor workers;
    private final ThreadPoolExecutor calls;
    private final ScheduledThreadPoolExecutor leases = new ScheduledThreadPoolExecutor(
            1, Thread.ofPlatform().daemon().name("eval-leases-", 0).factory());
    private final Map<String, Future<?>> active = new ConcurrentHashMap<>();

    EvaluationWorker(EvaluationPlan plans, EvaluationStore store, int parallelism) {
        this.plans = plans;
        this.store = store;
        require(parallelism > 0 && parallelism <= 16, "评测并发数应在 1 到 16 之间");
        workers = pool("eval-batch-", parallelism, 16);
        calls = pool("eval-call-", parallelism, parallelism);
        leases.setRemoveOnCancelPolicy(true);
    }

    private static ThreadPoolExecutor pool(String prefix, int threads, int queue) {
        return new ThreadPoolExecutor(
                threads,
                threads,
                0,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(queue),
                Thread.ofPlatform().daemon().name(prefix, 0).factory(),
                new ThreadPoolExecutor.AbortPolicy());
    }

    void run(String id, EvaluationPlan.Prepared prepared, List<EvaluationStore.Work> work, String operation) {
        var user = UserContextHolder.require().toBuilder().extra(Map.of()).build();
        // An active batch can legitimately own a worker for longer than a queued run's lease.
        var lease = leases.scheduleWithFixedDelay(
                () -> {
                    try (var ignored = UserContextHolder.openScope(user)) {
                        store.renewQueued(id);
                    } catch (RuntimeException e) {
                        LOG.warn(
                                "Unable to renew queued evaluation {} ({})",
                                id,
                                e.getClass().getSimpleName());
                    }
                },
                30,
                30,
                TimeUnit.SECONDS);
        try {
            workers.execute(() -> {
                lease.cancel(false);
                try (var ignored = UserContextHolder.openScope(user)) {
                    batch(id, prepared, work, operation, user);
                }
            });
        } catch (RejectedExecutionException busy) {
            lease.cancel(false);
            finish(id, "FAILED", "评测队列已满，请稍后重试");
        }
    }

    private void batch(
            String id,
            EvaluationPlan.Prepared prepared,
            List<EvaluationStore.Work> work,
            String operation,
            CurrentUser user) {
        var plan = prepared.plan();
        int timeout = plan.path("timeoutSeconds").asInt();
        boolean rescore = "RESCORE".equals(operation);
        try {
            if (!store.begin(id, timeout)) return;
            if (!rescore) plans.verify(plan, prepared.targetHash());
            boolean errors = false;
            long size = 0;
            for (var item : work) {
                if (!store.startItem(id, item.id(), timeout)) return;
                if (rescore && !"COMPLETED".equals(item.source().path("status").asText())) {
                    store.finishItem(
                            id,
                            item.id(),
                            item.source().get("observation"),
                            item.source().get("score"),
                            "原执行未完成，无法重新评分");
                    errors = true;
                    continue;
                }
                // If only the judge times out, keep the target output and never ask for a paid target retry.
                var fallback = new AtomicReference<Result>();
                FutureTask<Result> task = new FutureTask<>(() -> UserContextHolder.callAs(
                        user, () -> evaluate(plan, prepared.snapshot(), item, operation, fallback)));
                active.put(id, task);
                try {
                    if (!store.running(id)) return;
                    calls.execute(task);
                    Result result;
                    try {
                        result = task.get(timeout, TimeUnit.SECONDS);
                    } catch (TimeoutException ex) {
                        task.cancel(true);
                        result = fallback.get();
                        if (result == null) result = new Result(null, null, "用例执行超时，未自动重试");
                    }
                    if (result.observation() != null)
                        size += result.observation().toString().length();
                    if (result.score() != null)
                        size += result.score().toString().length();
                    if (size > 16_000_000) {
                        finish(id, "FAILED", "评测结果过大，已停止剩余任务，请拆分实验");
                        return;
                    }
                    store.finishItem(id, item.id(), result.observation(), result.score(), result.error());
                    if (result.error() != null) errors = true;
                } catch (CancellationException cancelled) {
                    return;
                } catch (ExecutionException | RejectedExecutionException ex) {
                    errors = true;
                    Throwable cause = ex.getCause() == null ? ex : ex.getCause();
                    LOG.warn(
                            "Evaluation item {} failed ({})",
                            item.id(),
                            cause.getClass().getSimpleName());
                    store.finishItem(
                            id,
                            item.id(),
                            null,
                            null,
                            "执行未完成 · " + cause.getClass().getSimpleName());
                } finally {
                    active.remove(id, task);
                }
            }
            if (!rescore) plans.verify(plan, prepared.targetHash());
            finish(id, errors ? "PARTIAL" : "COMPLETED", null);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            finish(id, "FAILED", "执行已中断");
        } catch (Exception e) {
            LOG.warn("Evaluation {} stopped ({})", id, e.getClass().getSimpleName());
            finish(id, "FAILED", e instanceof IllegalArgumentException ? "目标配置、权限或索引已变化，请重新预检" : "评测服务异常，请核对运行记录");
        }
    }

    private record Result(ObjectNode observation, ObjectNode score, String error) {}

    private Result evaluate(
            JsonNode plan,
            JsonNode snapshot,
            EvaluationStore.Work work,
            String operation,
            AtomicReference<Result> fallback) {
        var c = work.testCase();
        ObjectNode observation;
        boolean reuse = work.source() != null
                && "COMPLETED".equals(work.source().path("status").asText());
        if (reuse && "RETRY".equals(operation)) {
            JsonNode from = work.source();
            return new Result(
                    (ObjectNode) from.get("observation"),
                    from.path("machineScore").isObject()
                            ? (ObjectNode) from.get("machineScore")
                            : (ObjectNode) from.get("score"),
                    null);
        }
        if (reuse) observation = (ObjectNode) work.source().path("observation").deepCopy();
        else if (EvaluationPlan.offline(plan)) {
            var raw = plan.path("observations").path(c.get("caseKey").asText());
            observation = (ObjectNode) (raw.isArray() ? raw.path(work.repeatNo() - 1) : raw).deepCopy();
        } else
            observation = EvaluationConversation.execute(
                    plans.targets,
                    plan,
                    snapshot,
                    c.path("input"),
                    work.id(),
                    partial -> fallback.set(new Result(partial, plans.scoring.score(c, partial, plan), "多轮执行超时")));
        observation.remove("judge");
        observation = (ObjectNode) scrub(observation);
        require(observation.toString().length() <= 1_000_000, "观测结果过大");
        if (observation.has("turnError")
                || (!Set.of("SUCCEEDED", "COMPLETED", "SUCCESS")
                                .contains(observation.path("status").asText())
                        && !observation.path("status").equals(c.at("/expected/app/status")))) {
            var failure = plans.scoring.score(c, observation, plan);
            return new Result(observation, failure.path("critical").asBoolean() ? failure : null, "目标未成功完成");
        }
        if (plan.hasNonNull("judge")) {
            var preserved = observation.deepCopy();
            preserved.putObject("judge").put("error", "裁判超时，已保留执行结果，请复核或重新评分");
            fallback.set(new Result(preserved, plans.scoring.score(c, preserved, plan), null));
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
            try {
                require(plan.path("judgeHash").asText().equals(plans.judge.fingerprint(plan.get("judge"))), "裁判配置变更");
                observation.set("judge", plans.judge.evaluate(plan.get("judge"), c, observation));
            } catch (RuntimeException error) {
                observation.putObject("judge").put("error", "裁判未返回有效评分，请复核或重新评分");
            }
        }
        return new Result(observation, plans.scoring.score(c, observation, plan), null);
    }

    void finish(String id, String status, String reason) {
        store.tx.executeWithoutResult(t -> {
            var run = store.find(id, true);
            if (!run.active()) return;
            if (reason != null) store.stopItems(id, status.equals("CANCELLED") ? "CANCELLED" : "ERROR", reason);
            var summary = plans.scoring.summarize(store.items(run), run.plan());
            if (reason != null) {
                if (!"BLOCK".equals(summary.path("recommendation").asText())) summary.put("recommendation", "REVIEW");
                summary.withArray("reasons").add(reason);
            }
            store.finish(id, status, summary, reason);
        });
    }

    void cancel(String id) {
        finish(id, "CANCELLED", "已取消，已发出的请求可能仍产生费用");
        var task = active.get(id);
        if (task != null) task.cancel(true);
    }

    @Override
    public void close() {
        leases.shutdownNow();
        workers.shutdownNow();
        calls.shutdownNow();
    }
}
