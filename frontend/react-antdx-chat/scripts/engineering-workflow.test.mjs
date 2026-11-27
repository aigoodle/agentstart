import assert from "node:assert/strict";
import { test } from "node:test";
import { loadRuntimeModels } from "./test-runtime.mjs";
const [flow, model] = await loadRuntimeModels([
    "src/modules/engineering/workflow.ts",
    "src/modules/engineering/model.ts",
]);
const reduce = flow.workflowReducer;
const fresh = () => flow.initialWorkflow(model.defaultQuote);
const done = (state) => reduce(state, { type: "done", id: state.run.id });
function analyzed() {
    let state = reduce(fresh(), {
        type: "attach",
        name: "sample.pdf",
        size: 200,
        sample: true,
    });
    state = reduce(state, { type: "analyze" });
    return done(state);
}
function planned() {
    let state = reduce(analyzed(), { type: "finish", value: "anodize" });
    state = reduce(state, { type: "check-clear" });
    return done(reduce(state, { type: "process" }));
}
const quoted = () => done(reduce(planned(), { type: "quote" }));

test("review and manual finish decision gate process and quote generation", () => {
    let state = reduce(fresh(), { type: "quote" });
    assert.equal(state.run, null);
    state = reduce(analyzed(), { type: "check-clear" });
    assert.equal(state.checked.length, 3);
    state = reduce(state, { type: "check", id: "finish" });
    assert.equal(state.checked.length, 3);
    state = reduce(state, { type: "process" });
    assert.equal(state.run, null);
    state = planned();
    assert.equal(state.reviewed, true);
    assert.equal(state.processReady, true);
    assert.equal(state.processApproved, false);
    state = done(reduce(state, { type: "quote" }));
    assert.equal(flow.currentQuote(state), true);
});
test("natural language batch update creates a new immutable, cheaper-per-unit quote", () => {
    let state = quoted();
    const original = structuredClone(state.versions[0]);
    state = reduce(state, { type: "say", text: "改为 200 件重新报价" });
    assert.equal(state.input.quantity, 200);
    assert.equal(state.run.kind, "quote");
    assert.equal(flow.currentQuote(state), false);
    state = done(state);
    assert.deepEqual(state.versions[0], original);
    assert.equal(state.versions[1].version, 2);
    assert.equal(state.versions[1].input.quantity, 200);
    assert.ok(
        model.calculateQuote(state.versions[1].input).unit <
            model.calculateQuote(original.input).unit,
    );
});
test("changing material requires review and process reapproval while preserving quote history", () => {
    let state = reduce(quoted(), { type: "say", text: "材料改为 304" });
    assert.equal(state.input.material, "304");
    assert.equal(state.input.minutes, 28);
    assert.equal(state.reviewed, false);
    assert.equal(state.processReady, false);
    assert.equal(state.processApproved, false);
    assert.equal(state.stage, "review");
    assert.equal(state.finish, null);
    assert.equal(state.checked.includes("finish"), false);
    assert.equal(state.input.finish, 0);
    const incompatible = reduce(state, { type: "finish", value: "anodize" });
    assert.equal(incompatible.finish, null);
    assert.match(incompatible.messages.at(-1).text, /仅适用于铝合金/);
    state = reduce(state, { type: "quote" });
    assert.equal(state.run, null);
    assert.equal(state.versions.length, 1);
});
test("finish changes invalidate downstream work and require explicit recheck", () => {
    let state = reduce(quoted(), { type: "say", text: "不做表面处理" });
    assert.equal(state.input.finish, 0);
    assert.equal(state.finish, "plain");
    assert.equal(state.checked.includes("finish"), false);
    assert.equal(state.reviewed, false);
    assert.equal(flow.currentQuote(state), false);
    state = reduce(state, { type: "process" });
    assert.equal(state.run, null);
});
test("invalid natural language parameters cannot overwrite a valid quote", () => {
    for (const text of [
        "改为 0 件",
        "改为 -10 件",
        "改为 1.5 件",
        "毛利率 100%",
        "毛利率 -5%",
    ]) {
        const before = quoted();
        const after = reduce(before, { type: "say", text });
        assert.deepEqual(after.input, before.input, text);
        assert.equal(after.run, null, text);
        assert.equal(flow.currentQuote(after), true, text);
    }
});
test("cancel, reset and subsequent runs ignore stale timer completions", () => {
    let state = reduce(analyzed(), { type: "analyze" });
    const obsolete = state.run.id;
    state = reduce(state, { type: "cancel" });
    assert.equal(reduce(state, { type: "done", id: obsolete }), state);
    state = reduce(state, { type: "reset", input: model.defaultQuote });
    state = reduce(state, {
        type: "attach",
        name: "sample.pdf",
        size: 200,
        sample: true,
    });
    state = reduce(state, { type: "analyze" });
    assert.notEqual(state.run.id, obsolete);
    assert.equal(reduce(state, { type: "done", id: obsolete }), state);
    state = done(state);
    assert.equal(state.analyzed, true);
});
test("feature questions locate drawing evidence and unrecognized requests do not fabricate execution", () => {
    let state = reduce(analyzed(), { type: "say", text: "安装孔的公差是多少" });
    assert.equal(state.highlight, "holes");
    assert.equal(state.stage, "review");
    assert.match(state.messages.at(-1).text, /7.98–8.02/);
    state = reduce(state, { type: "say", text: "把生产任务发给供应商" });
    assert.equal(state.run, null);
    assert.match(state.messages.at(-1).text, /后续接入真实智能体/);
});
test("editing a checked feature revokes process approval and historical quote validity", () => {
    const state = reduce(quoted(), { type: "check", id: "holes" });
    assert.equal(state.checked.length, 3);
    assert.equal(state.processApproved, false);
    assert.equal(flow.currentQuote(state), false);
    assert.equal(state.versions.length, 1);
});
