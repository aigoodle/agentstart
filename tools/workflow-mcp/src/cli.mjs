#!/usr/bin/env node
import { readFile } from 'node:fs/promises';
import { realpathSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { resolve } from 'node:path';
import * as z from 'zod/v4';
import { clientFromEnv, AgentStartError } from './client.mjs';
import { createTools, invokeTool } from './tools.mjs';

export async function main(args = process.argv.slice(2)) {
  const [command = 'help', ...rest] = args;
  if (command === 'serve' && rest.length === 0) {
    const { serve } = await import('./server.mjs');
    await serve();
    return;
  }
  const print = value => process.stdout.write(`${JSON.stringify(value, null, 2)}\n`);
  if (command === 'config' && rest.length === 0) {
    const path = fileURLToPath(import.meta.url);
    process.stdout.write(`[mcp_servers.agentstart_workflow]\ncommand = ${JSON.stringify(process.execPath)}\nargs = [${JSON.stringify(path)}, "serve"]\nenv_vars = ["AGENTSTART_BASE_URL", "AGENTSTART_TOKEN", "AGENTSTART_TIMEOUT_MS"]\nstartup_timeout_sec = 20\ntool_timeout_sec = 120\n`);
    return;
  }
  if (command === 'help') {
    process.stdout.write('AgentStart workflow MCP / CLI\n  serve                        Start stdio MCP server\n  tools                        List tools and JSON schemas\n  call TOOL --json JSON         Invoke tool with JSON object\n  call TOOL --file FILE         Invoke tool with arguments from JSON file\n  config                       Print Codex TOML config (no secrets)\n  doctor                       Check API connectivity and node discovery\nEnv: AGENTSTART_BASE_URL (full /agent-start URL), AGENTSTART_TOKEN, AGENTSTART_TIMEOUT_MS\n');
    return;
  }
  const client = clientFromEnv();
  const tools = createTools(client);
  if (command === 'tools' && rest.length === 0) {
    print([...tools.values()].map(({ execute, inputSchema, ...tool }) => ({ ...tool, inputSchema: z.toJSONSchema(inputSchema) })));
  } else if (command === 'doctor' && rest.length === 0) {
    const types = await client.request('/node-types');
    print({ ok: true, nodeTypeCount: types.length, note: 'Connectivity only. Validate an example to check /workflows/validate is installed.' });
  } else if (command === 'call' && rest.length === 3 && ['--json', '--file'].includes(rest[1])) {
    const raw = rest[1] === '--file' ? await readFile(rest[2], 'utf8') : rest[2];
    print(await invokeTool(tools, rest[0], JSON.parse(raw)));
  } else throw new AgentStartError('usage', 'Invalid command. Run with help for usage.');
}

if (process.argv[1] && realpathSync(resolve(process.argv[1])) === fileURLToPath(import.meta.url)) {
  main().catch(error => {
    const output = error instanceof AgentStartError ? error.toJSON() : { code: 'cli_error', message: 'Invalid JSON, file, configuration or unexpected error. Run help and check inputs.' };
    process.stderr.write(`${JSON.stringify(output)}\n`);
    process.exitCode = 1;
  });
}
