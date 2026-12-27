#!/usr/bin/env node
// Offline fixture for the Worker tests and the Java/Node integration test only.
import { readFile, writeFile, symlink, link, rename } from 'node:fs/promises'
import { spawn } from 'node:child_process'

let prompt = ''
for await (const chunk of process.stdin.setEncoding('utf8')) prompt += chunk
const { instruction, inputs, requiredFiles } = JSON.parse(prompt.trim().split('\n').at(-1))
if (process.env.AGENTSTART_WORKER_TOKEN || process.env.AGENTSTART_CODEX_URL || process.env.UNRELATED_KEY ||
    !prompt.includes('AgentStart 任务交付') || process.argv.includes('--trust') ||
    !process.argv.includes('--output-schema') || !process.argv.includes('workspace-write')) process.exit(42)
if (instruction.includes('[wait]')) {
  const child = spawn(process.execPath, ['-e', 'setInterval(() => {}, 1000)'])
  await writeFile('waiting', JSON.stringify([process.pid, child.pid]))
  setInterval(() => {}, 1000)
} else {
  const outcome = instruction.includes('[blocked]') ? 'BLOCKED' : instruction.includes('[fail]') ? 'FAILED' : 'DONE'
  const files = outcome === 'DONE' ? requiredFiles : []
  const report = 'mock-report\n' + (await Promise.all(inputs.map(path => readFile(path, 'utf8')))).join('')
  for (const name of files) {
    const target = 'out/' + name
    if (instruction.includes('[missing]')) continue
    if (instruction.includes('[symlink]')) await symlink('../in', target)
    else if (instruction.includes('[hardlink]')) {
      await writeFile('other', report)
      await link('other', target)
    } else await writeFile(target, name.endsWith('.json') ? JSON.stringify({ report }) : report)
  }
  if (instruction.includes('[swap]')) {
    await rename('out', 'other')
    await symlink('other', 'out')
  }
  if (instruction.includes('[extra]')) await writeFile('out/extra.txt', 'undeclared')
  const text = JSON.stringify({ outcome, text: 'mock-ok', files })
  console.log(JSON.stringify({ type: 'item.completed', item: { id: 'item_0', type: 'agent_message', text } }))
  if (!instruction.includes('[partial]')) console.log(JSON.stringify({ type: 'turn.completed' }))
  if (instruction.includes('[crash]')) process.exitCode = 1
}
