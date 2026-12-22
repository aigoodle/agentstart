import test from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { fileURLToPath } from 'node:url';
import { Client } from '@modelcontextprotocol/client';
import { StdioClientTransport } from '@modelcontextprotocol/client/stdio';

test('official MCP client initializes stdio, discovers tools and calls authenticated backend', async () => {
  const calls = [];
  const backend = createServer(async (req, res) => {
    assert.equal(req.headers.authorization, 'Bearer integration-test-token');
    const chunks = [];
    for await (const chunk of req) chunks.push(chunk);
    const body = chunks.length ? JSON.parse(Buffer.concat(chunks)) : undefined;
    calls.push({ path: req.url, method: req.method, body });
    let data;
    if (req.url.endsWith('/node-types')) data = [{ name: 'START', category: 'flow' }];
    else if (req.url.endsWith('/workflow-examples')) data = [];
    else if (req.url.endsWith('/validate')) {
      if (!body.graph.nodes.some(n => n.type === 'START')) {
        res.setHeader('Content-Type', 'application/json');
        return res.end(JSON.stringify({ code: 'invalid_start_count', message: 'Workflow must contain exactly one START node' }));
      }
      data = { valid: true };
    } else data = [];
    res.setHeader('Content-Type', 'application/json');
    res.end(JSON.stringify({ code: 'ok', data }));
  });
  await new Promise((resolve, reject) => { backend.once('error', reject); backend.listen(0, '127.0.0.1', resolve); });
  const transport = new StdioClientTransport({ command: process.execPath,
    args: [fileURLToPath(new URL('../src/cli.mjs', import.meta.url)), 'serve'],
    env: { AGENTSTART_BASE_URL: `http://127.0.0.1:${backend.address().port}/agent-start`, AGENTSTART_TOKEN: 'integration-test-token' }, stderr: 'pipe' });
  const client = new Client({ name: 'workflow-integration-test', version: '1.0.0' });
  try {
    await client.connect(transport);
    const { tools } = await client.listTools();
    assert.equal(tools.length, 14);
    assert.equal(tools.find(t => t.name === 'workflow_run').annotations.readOnlyHint, false);
    assert.equal(tools.find(t => t.name === 'workflow_validate').annotations.readOnlyHint, true);
    const contractResult = await client.callTool({ name: 'workflow_contract', arguments: {} });
    const { example } = JSON.parse(contractResult.content[0].text);
    const catalog = await client.callTool({ name: 'workflow_catalog', arguments: {} });
    assert.equal(JSON.parse(catalog.content[0].text).nodeTypes[0].name, 'START');
    const result = await client.callTool({ name: 'workflow_validate', arguments: { graph: example } });
    assert.deepEqual(JSON.parse(result.content[0].text), { valid: true });
    const error = await client.callTool({ name: 'workflow_validate', arguments: { graph: { nodes: [{ id: 'end', type: 'END' }], edges: [] } } });
    assert.equal(error.isError, true);
    assert.match(error.content[0].text, /invalid_start_count/);
    const invalid = await client.callTool({ name: 'workflow_get_draft', arguments: { appId: '' } });
    assert.equal(invalid.isError, true);
    assert.equal(calls.length, 4);
  } finally {
    await client.close();
    await transport.close();
    await new Promise(resolve => backend.close(resolve));
  }
});
