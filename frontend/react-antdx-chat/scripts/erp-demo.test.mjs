import assert from "node:assert/strict";
import { test } from "node:test";
import { mkdtemp, mkdir, readFile, rm, writeFile } from "node:fs/promises";
import path from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";
import ts from "typescript";

const cache = fileURLToPath(new URL("../node_modules/.tmp/", import.meta.url));
await mkdir(cache, { recursive: true });
const dir = await mkdtemp(path.join(cache, "erp-tests-"));
let agent, catalog;
try {
    for (const name of ["demo-data", "catalog", "demo-agent"]) {
        const source = await readFile(
            new URL(`../modules/erp/src/services/${name}.ts`, import.meta.url),
            "utf8",
        );
        const output = ts
            .transpileModule(source, {
                compilerOptions: {
                    module: ts.ModuleKind.ESNext,
                    target: ts.ScriptTarget.ES2023,
                },
            })
            .outputText.replace(/from (["'])\.\/(demo-data|catalog)\1/g, 'from "./$2.mjs"');
        await writeFile(path.join(dir, `${name}.mjs`), output);
    }
    agent = await import(pathToFileURL(path.join(dir, "demo-agent.mjs")));
    catalog = await import(pathToFileURL(path.join(dir, "catalog.mjs")));
} finally {
    await rm(dir, { recursive: true, force: true });
}

test("supplier delivery questions are not misclassified as sales delivery", () => {
    const result = agent.buildDemoPlan("评估供应商的交付表现", "overview");
    assert.equal(result.kind, "supplier");
    assert.equal(result.facts[0].label, "精工传动");
});

test("explicit request overrides the active business tab", () => {
    assert.equal(
        agent.buildDemoPlan("检查库存预警并给出补货建议", "sales").kind,
        "replenishment",
    );
    assert.equal(
        agent.buildDemoPlan("整理客户回款要点", "inventory").kind,
        "customer",
    );
});

test("replenishment accounts for reserved stock and existing purchase orders", () => {
    const result = agent.buildDemoPlan("检查库存并给出补货建议", "overview");
    assert.equal(result.facts.length, 3);
    assert.match(
        result.facts.find((item) => item.label === "伺服电机").value,
        /可用 18 \/ 在途 60 \/ 建议追加 2 台/,
    );
    assert.match(
        result.facts.find((item) => item.label === "直线导轨").value,
        /建议追加 72 套/,
    );
    const switchDraft = result.draftItems.find(
        (item) => item.name === "接近开关",
    );
    assert.match(switchDraft.detail, /无需追加采购/);
    assert.match(switchDraft.detail, /100 只/);
});

test("specific order analysis only includes the selected order", () => {
    const result = agent.buildDemoPlan(
        "分析销售订单XSDD20261126001的交付风险",
        "inventory",
    );
    assert.equal(result.kind, "sales");
    assert.equal(result.draftItems.length, 1);
    assert.equal(result.draftItems[0].name, "XSDD20261126001");
});

test("record filters combine status and text without mutating fixtures", () => {
    const data = catalog.resources.inventory;
    assert.equal(catalog.filterRecords(data, "", "库存预警").length, 3);
    assert.equal(
        catalog.filterRecords(data, "  HGR20  ", "库存预警")[0].id,
        "SP0002",
    );
    assert.equal(catalog.filterRecords(data, "不存在", "全部").length, 0);
    assert.equal(data.records.length, 6);
});
