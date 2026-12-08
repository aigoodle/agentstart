import assert from "node:assert/strict";
import { test } from "node:test";
import { loadRuntimeModels } from "./test-runtime.mjs";
const [aps, mes, engineering, studio, applications] = await loadRuntimeModels([
    "modules/aps/src/model.ts",
    "modules/mes/src/model.ts",
    "modules/engineering/src/model.ts",
    "modules/studio/src/model.ts",
    "packages/sdk/src/applications.ts",
]);

test("APS detects overlapping resource assignments and late work", () => {
    const metrics = aps.scheduleMetrics(aps.initialOperations);
    assert.equal(metrics.conflicts, 2);
    assert.equal(metrics.late, 1);
});
test("both APS strategies respect resources, release dates and predecessors", () => {
    for (const strategy of ["due", "short"]) {
        const result = aps.scheduleOperations(aps.initialOperations, strategy);
        assert.equal(result.length, aps.initialOperations.length);
        for (const operation of result)
            assert.deepEqual(
                aps.operationIssues(operation, result),
                [],
                operation.id,
            );
    }
});
test("urgent order and machine blackout are handled without overlapping operations", () => {
    const blackout = [{ resource: "CNC-02", start: 4, end: 8 }];
    const result = aps.scheduleOperations(
        [...aps.initialOperations, aps.urgentOperation],
        "due",
        blackout,
    );
    for (const operation of result)
        assert.deepEqual(
            aps.operationIssues(operation, result, blackout),
            [],
            operation.id,
        );
    assert.ok(result.find((item) => item.id === "OP-URGENT").start < 9);
});
test("APS rejects missing dependencies and invalid manual time values", () => {
    assert.throws(
        () =>
            aps.scheduleOperations(
                [{ ...aps.initialOperations[0], previous: "missing" }],
                "due",
            ),
        /依赖/,
    );
    assert.ok(
        aps.operationIssues({ ...aps.initialOperations[0], start: NaN }, [])
            .length > 0,
    );
    assert.ok(
        aps.operationIssues(
            { ...aps.initialOperations[0], resource: "QC-01" },
            [],
        ).length > 0,
    );
});
test("MES prevents over-reporting, fractional quantities and reporting before start", () => {
    const order = mes.workOrders[0];
    assert.throws(() => mes.applyReport(order, 1000, 0), /剩余/);
    assert.throws(() => mes.applyReport(order, 1.2, 0), /整数/);
    assert.throws(() => mes.applyReport(mes.workOrders[1], 1, 0), /先开工/);
    const next = mes.applyReport(order, 30, 2);
    assert.equal(next.state, "已完成");
    assert.equal(next.good + next.rejected, next.planned);
    assert.equal(order.good, 46);
});
test("inspection includes tolerance boundaries and rejects out-of-tolerance dimensions", () => {
    assert.ok(
        mes.inspectDimensions([8.02, 63.95, 0.03]).every((item) => item.passed),
    );
    const result = mes.inspectDimensions([8.03, 64, -0.01]);
    assert.equal(result[0].passed, false);
    assert.equal(result[2].passed, false);
});
test("quote uses gross margin rather than markup and reconciles rounded unit totals", () => {
    const input = engineering.defaultQuote;
    const quote = engineering.calculateQuote(input);
    assert.equal(quote.unit, Math.round((quote.cost / 0.75) * 100) / 100);
    assert.equal(
        quote.total,
        Math.round(quote.unit * input.quantity * 100) / 100,
    );
    assert.ok(
        engineering.calculateQuote({ ...input, quantity: 800 }).cost <
            quote.cost,
    );
    assert.ok(engineering.quoteCsv(input).includes("未对外发送"));
});
test("quote rejects zero batches and invalid margin or nonfinite inputs", () => {
    for (const update of [
        { quantity: 0 },
        { margin: 100 },
        { hourlyRate: NaN },
        { quantity: 1.5 },
    ]) {
        assert.throws(() =>
            engineering.calculateQuote({
                ...engineering.defaultQuote,
                ...update,
            }),
        );
    }
});
test("creative reference modes require a source, image creation requires a prompt", () => {
    assert.ok(studio.validateStudioInput("image-video", "镜头推进", false));
    assert.ok(studio.validateStudioInput("remix", "夏日风格", false));
    assert.ok(studio.validateStudioInput("image", "  ", true));
    assert.equal(studio.validateStudioInput("video", "镜头推进", false), "");
    assert.equal(new Set(studio.scenarios.map((item) => item.path)).size, 7);
});
test("application search combines category and multiple keywords across metadata", () => {
    const items = [
        {
            id: "a",
            label: "APS 智能排产",
            application: {
                category: "制造运营",
                summary: "交互甘特图",
                tags: ["产能"],
            },
        },
        {
            id: "b",
            label: "文生视频",
            application: {
                category: "内容创作",
                summary: "视频预览",
                tags: ["镜头"],
            },
        },
    ];
    assert.equal(
        applications.searchApplications(items, "aps 甘特图", "制造运营")[0].id,
        "a",
    );
    assert.equal(
        applications.searchApplications(items, "视频", "制造运营").length,
        0,
    );
    assert.equal(applications.searchApplications(items, "不存在").length, 0);
});
