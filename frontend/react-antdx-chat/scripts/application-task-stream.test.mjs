import { test, afterEach } from 'node:test';
import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';
import { build } from 'vite';

const [{ output }] = await build({
    configFile: false, logLevel: 'silent', envFile: false,
    resolve: { conditions: ['source', 'browser', 'module'] },
    build: { write: false, minify: false, lib: {
        entry: fileURLToPath(new URL('../packages/client/src/application-chat.ts', import.meta.url)), formats: ['es'],
    } },
});
const { invokeApplication } = await import(`data:text/javascript;base64,${Buffer.from(output[0].code).toString('base64')}`);
const originalFetch = globalThis.fetch;
afterEach(() => { globalThis.fetch = originalFetch; });

const request = { appCode: 'text2image', query: '画一棵树', signal: new AbortController().signal };
const card = { cardId: 'node-1', type: 'image', title: '生成商品图', seq: 0, status: 'RUNNING' };
const image = { artifactId: '2131031895779950594', kind: 'image', url: 'https://store.example/output.png' };
const headers = { 'Content-Type': 'text/event-stream;charset=UTF-8' };
const frame = (event, payload) => `event: ${event}\r\ndata: ${JSON.stringify(payload)}\r\n\r\n`;

test('one request shows the task before a delayed result and preserves only text in answer', { timeout: 4000 }, async () => {
    let controller, calls = 0, returned = false;
    globalThis.fetch = async (url, { body }) => {
        calls++;
        assert.equal(url, '/chatapi/agent-start/internal/apps/by-code/text2image/chat/completions');
        assert.equal(JSON.parse(body).stream, true);
        return new Response(new ReadableStream({ start(c) { controller = c; } }), { headers });
    };
    function send(text) {
        const bytes = new TextEncoder().encode(text);
        for (const byte of bytes) controller.enqueue(Uint8Array.of(byte));
    }
    let created;
    const ready = new Promise(resolve => { created = resolve; });
    const tasks = [], progress = [];
    const result = invokeApplication({ ...request,
        onTaskEvent(event) { tasks.push(event); created(); },
        onProgress(text) { progress.push(text); },
    }).then(response => { returned = true; return response; });
    send(': keep-alive\r\n\r\n' + frame('workflow_started', { conversation_id: 'thread-1' }) +
        'id: 2\r\nevent: task_card\r\ndata: {"cardId":"node-1","type":"image",\r\ndata: "title":"生成商品图","seq":0,"status":"RUNNING"}\r\n\r\n');
    await ready;
    assert.equal(returned, false);
    assert.deepEqual(tasks, [{ event: 'task_card', ...card }]);
    send(frame('message', { choices: [{ delta: { content: '开始' } }] }) +
        frame('node_progress', { status: 'QUEUED' }) +
        'event: task_status\ndata: {invalid}\n\n' +
        frame('task_status', { cardId: card.cardId, seq: 1, status: 'RUNNING', stage: '上传中', choices: [{ delta: { content: '不可见' } }] }) +
        frame('task_status', { cardId: card.cardId, seq: 2, status: 'SUCCEEDED', result: { files: [image] } }) +
        frame('message', { choices: [{ delta: { content: '结束' } }] }) +
        frame('workflow_finished', { run_id: 'r', status: 'succeeded', outputs: { files: [image] } }) +
        'data: [DONE]');
    controller.close();
    assert.deepEqual(await result, { answer: '开始结束', outputs: { files: [image] }, run_id: 'r', conversation_id: 'thread-1' });
    assert.deepEqual(progress, ['正在处理图片创作需求']);
    assert.equal(tasks[1].stage, '上传中');
    assert.equal(tasks[2].status, 'SUCCEEDED');
    assert.deepEqual(tasks[2].result.files, [image]);
    assert.equal(calls, 1);
});

test('all video applications accept wrapped task events with ordinary Dify messages', async () => {
    for (const appCode of ['text2video', 'image2video', 'digital-human']) {
        const tasks = [];
        globalThis.fetch = async (url, { body }) => {
            assert.equal(url, `/chatapi/agent-start/internal/apps/by-code/${appCode}/chat/completions`);
            assert.equal(JSON.parse(body).stream, true);
            return new Response([
                { event: 'task_card', data: { ...card, type: 'video' } },
                { event: 'message', answer: '保留文本' },
                { event: 'task_status', data: { cardId: card.cardId, seq: 1, status: 'SUCCEEDED' } },
                { event: 'workflow_finished', data: { run_id: 'video-run', outputs: { answer: '结果' }, status: 'succeeded' } },
            ].map(payload => 'data: ' + JSON.stringify(payload) + '\n\n').join(''), { headers });
        };
        const result = await invokeApplication({ ...request, appCode, onTaskEvent: event => tasks.push(event) });
        assert.deepEqual(tasks.map(event => event.status), ['RUNNING', 'SUCCEEDED']);
        assert.equal(result.answer, '保留文本');
        assert.equal(result.outputs.answer, '结果');
        assert.equal(result.run_id, 'video-run');
    }
});

test('failed status remains separate from terminal workflow error, and a lost stream is never resubmitted', async () => {
    let calls = 0;
    const tasks = [];
    globalThis.fetch = async () => {
        const end = ++calls === 1
            ? frame('task_status', { cardId: card.cardId, seq: 1, status: 'FAILED', error: { message: '模型繁忙', retryable: true } }) +
              frame('workflow_finished', { status: 'failed', error: { message: '模型繁忙' } })
            : '';
        return new Response(frame('task_card', card) + end, { headers });
    };
    const run = () => invokeApplication({ ...request, onTaskEvent: event => tasks.push(event) });
    await assert.rejects(run(), /模型繁忙/);
    assert.deepEqual(tasks[1].error, { message: '模型繁忙', retryable: true });
    await assert.rejects(run(), /后台任务可能仍在运行/);
    assert.equal(calls, 2);
});
