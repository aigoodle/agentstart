import { mkdtemp, mkdir, readFile, rm, writeFile } from "node:fs/promises";
import { fileURLToPath, pathToFileURL } from "node:url";
import path from "node:path";
import ts from "typescript";
/** Load actual TS model modules without adding a second application test toolchain. */
export async function loadRuntimeModels(paths) {
    const root = fileURLToPath(new URL("../", import.meta.url));
    const cache = path.join(root, "node_modules/.tmp");
    await mkdir(cache, { recursive: true });
    const temp = await mkdtemp(path.join(cache, "scenario-tests-"));
    const artifactSource = await readFile(path.join(root, 'packages/sdk/src/artifacts.ts'), 'utf8');
    await writeFile(path.join(temp, 'artifacts.mjs'), ts.transpileModule(artifactSource, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023 } }).outputText);
    const taskSource = await readFile(path.join(root, 'packages/sdk/src/task-cards.ts'), 'utf8');
    await writeFile(path.join(temp, 'task-cards.mjs'), ts.transpileModule(taskSource, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023 } }).outputText.replace("'./artifacts'", "'./artifacts.mjs'"));
    const dependency = await readFile(path.join(root, 'packages/sdk/src/submission.ts'), 'utf8');
    await writeFile(path.join(temp, 'submission.mjs'), ts.transpileModule(dependency, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023 } }).outputText.replace("'./artifacts'", "'./artifacts.mjs'"));
    const results = [];
    try {
        for (const [index, name] of paths.entries()) {
            const source = await readFile(path.join(root, name), "utf8");
            const output = ts.transpileModule(source, {
                compilerOptions: {
                    module: ts.ModuleKind.ESNext,
                    target: ts.ScriptTarget.ES2023,
                },
            }).outputText.replace("'./task-cards'", "'./task-cards.mjs'").replace("'./submission'", "'./submission.mjs'").replace("'./artifacts'", "'./artifacts.mjs'");
            const target = path.join(temp, `${index}.mjs`);
            await writeFile(target, output);
            results.push(await import(pathToFileURL(target)));
        }
    } finally {
        await rm(temp, { recursive: true, force: true });
    }
    return results;
}
