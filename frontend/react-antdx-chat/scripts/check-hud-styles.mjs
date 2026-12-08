// Run from either project: node scripts/check-hud-styles.mjs
import { readFile } from 'node:fs/promises';
import assert from 'node:assert/strict';
const frontend = new URL('../../', import.meta.url);
for (const name of ['hud-panel.css', 'border-flow.css']) {
  const [vue, react] = await Promise.all([
    readFile(new URL(`vue-agentstart/src/ui/${name}`, frontend), 'utf8'),
    readFile(new URL(`react-antdx-chat/packages/ui/src/styles/${name}`, frontend), 'utf8'),
  ]);
  assert.equal(vue, react, `${name} differs: update both project-local copies together`);
  console.log(`OK ${name}: both project-local copies match`);
}
