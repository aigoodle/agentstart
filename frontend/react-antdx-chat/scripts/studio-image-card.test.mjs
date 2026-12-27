import assert from 'node:assert/strict';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { build } from 'vite';

// Bundle the actual studio card and media components, sharing React with the SSR renderer.
const [{ output }] = await build({
    configFile: false, envFile: false, logLevel: 'silent',
    resolve: { conditions: ['source', 'browser', 'module'] },
    plugins: [{
        name: 'chat-media-entry',
        resolveId(id) {
            if (id.endsWith('/chat-media') || id === 'chat-media') return '\0chat-media';
        },
        load(id) {
            if (id.endsWith('/conversation-execution.ts')) return 'export const useCreationConversation = () => () => {}';
            if (id === '\0chat-media') return `
                export { Result } from "${fileURLToPath(new URL('../modules/studio/src/ConversationResult.tsx', import.meta.url))}";
                export { Result as Human } from "${fileURLToPath(new URL('../modules/digital-human/src/ConversationResult.tsx', import.meta.url))}";
                export { createProject } from "${fileURLToPath(new URL('../modules/digital-human/src/model.ts', import.meta.url))}";
                export { default as Tasks } from "${fileURLToPath(new URL('../packages/chat/src/CreationTasks.tsx', import.meta.url))}";
            `;
        },
    }, {
        name: 'studio-card-ssr',
        enforce: 'pre',
        resolveId(id) {
            if (['react', 'react/jsx-runtime', 'antd', '@ant-design/icons'].includes(id))
                return { id: import.meta.resolve(id), external: true };
        },
        load(id) {
            if (id.endsWith('/useArtifactUrl.ts')) return 'export const useArtifactUrl = src => ({ url: src });';
            if (id.endsWith('.png')) return 'export default "sample.png"';
            if (id.endsWith('.mp4')) return `export default ${JSON.stringify(id.split('/').at(-1))}`;
        },
    }],
    build: { write: false, lib: {
        entry: 'chat-media',
        formats: ['es'],
    } },
});
const { Result, Human, createProject, Tasks } = await import('data:text/javascript;base64,' + Buffer.from(output[0].code).toString('base64'));
const image = { mode: 'image', prompt: '修改为午后的窗边自然光', imageSettingsExplicit: true, ratio: '1:1', style: '商业摄影' };
const task = { cardId: 'image-1', type: 'image', status: 'RUNNING', startedAt: Date.now(), seq: 1, stage: '正在结合参考图生成新版本' };
const old = { ...image, generated: true, files: [{ kind: 'image', url: '/previous.png' }, { kind: 'image', url: '/older.png' }] };
const legacy = { ...image, generated: true, imageUrl: old.files[0].url, images: old.files };
const render = (data, task) => renderToStaticMarkup(createElement(Result, { data, task, onEdit() {}, onReuse() {} }));
const activeButtons = html => (html.match(/<button\b[^>]*>[\s\S]*?<\/button>/g) ?? [])
    .filter(button => !/\bdisabled\b/.test(button.split('>')[0])).join('');

const clip = { mode: 'video', duration: 10, prompt: '沿河岸缓慢推进', ratio: '9:16', style: '胶片质感',
    generated: true, videoUrl: '/previous.mp4' };
const file = (id, kind = 'image') => ({ artifactId: String(id), kind, url: '/agent-start/artifacts/' + id + '/content' });
const tasks = (cards, props = {}) => renderToStaticMarkup(createElement(Tasks, {
    taskCards: cards, text: '', streaming: false, children: value => value, ...props,
}));

test('one quiet status line replaces placeholders and hides stale and intermediate results', () => {
    for (const data of [image, old, legacy, clip, { ...clip, mode: 'image-video' }]) {
        assert.equal(render(data, task), '');
        assert.equal(render(data, { ...task, status: 'SUCCEEDED' }), '');
    }
    const html = tasks([task], { streaming: true });
    assert.match(html, /role="status"/);
    assert.ok(html.includes(task.stage));
    assert.doesNotMatch(html, /<img|<video|<button|media-result|<time/);
    assert.match(tasks([], { streaming: true, progress: '正在添加字幕…' }), /正在添加字幕/);
    const done = { ...task, status: 'SUCCEEDED', result: { files: [file(123)] } };
    assert.doesNotMatch(tasks([done], { streaming: true }), /<img|下载|已完成/);
    assert.doesNotMatch(tasks([done]), /正在整理|已完成|任务完成/);
    assert.equal(tasks([{ ...done, showOnSuccess: false }]), '');
});

test('failure, cancellation and interruption stop the spinner without duplicating the error', () => {
    for (const status of ['FAILED', 'CANCELLED', 'INTERRUPTED']) {
        const stage = status === 'FAILED' ? '请重新上传参考图' : '已停止等待';
        const current = { ...task, status, stage, error: status === 'FAILED' ? { message: stage, retryable: true } : undefined };
        const html = tasks([current], { text: stage });
        assert.equal(html.split(stage).length, 2);
        assert.doesNotMatch(html, /anticon-loading|下载|<img|<video/);
        assert.equal(render(old, current), '');
    }
});

test('final images share a gallery and a single footer without the full prompt or parameter panel', () => {
    for (const data of [old, legacy]) {
        const html = render(data);
        assert.match(html, /media-gallery/);
        assert.equal(html.match(/<img /g)?.length, 2);
        assert.equal(html.match(/aria-label="媒体操作"/g)?.length, 1);
        assert.match(activeButtons(html), /下\s*载[\s\S]*编\s*辑[\s\S]*沿用参数/);
        assert.doesNotMatch(html, /<dl|创作描述|商业摄影|图片创作结果|样片/);
    }
    assert.match(render({ ...image, generated: true, files: [file(456)] }), /下载原图/);
    assert.match(render(image), /图片样片/);
    assert.equal(render({ ...image, replyOnly: true }), '');
});

test('only final video is playable with bottom actions, not the submitted first frame', () => {
    const html = render({ ...clip, mode: 'image-video', videoUrl: undefined, firstFrameId: '489', files: [file(123, 'video')] });
    assert.match(html, /<video[^>]*src="\/agent-start\/artifacts\/123\/content"[^>]*controls/);
    assert.match(activeButtons(html), /下载视频[\s\S]*编\s*辑[\s\S]*沿用参数/);
    assert.doesNotMatch(html, /previous|样片|489|参考首帧|<dl/);
    assert.match(render({ mode: 'remix', duration: 5 }), /视频样片/);
});

test('task files, JSON responses and module blocks deduplicate individual results, not entire turns', () => {
    const done = { ...task, status: 'SUCCEEDED', result: { files: [file(1), file(12), file(13, 'video')] } };
    const html = tasks([done, done], { text: JSON.stringify({ text: '第 1 版', files: [file(12), file(12)] }),
        blocks: [{ data: { files: [file(13, 'video')] } }] });
    assert.equal(html.match(/<img /g)?.length, 2);
    assert.doesNotMatch(html, /<video|artifactId/);
    const blocks = [{ data: { files: [file(13, 'video')], original: file(14, 'video') } }];
    const widget = tasks([{ ...done, result: { files: [file(14, 'video')] } }], { blocks, renderBlockMedia: true });
    assert.match(widget, /<video[^>]*artifacts\/13\//);
    assert.doesNotMatch(widget, /artifacts\/14\//);
    assert.match(tasks([done], { text: '![图片](/agent-start/artifacts/12/content)' }), /<video/);
    assert.doesNotMatch(tasks([done], { text: '![图片](/agent-start/artifacts/12/content)' }), /<img[^>]*artifacts\/12\//);
});

test('digital human final and legacy results share the player; only unburned versions offer composition', () => {
    const data = { project: createProject(), files: [file(345, 'video')] };
    const human = value => renderToStaticMarkup(createElement(Human, { data: value, onEdit() {}, onReuse() {} }));
    const html = human({ ...data, captionMode: 'burned', original: file(123, 'video') });
    assert.match(html, /<video[\s\S]*媒体操作[\s\S]*下载视频/);
    assert.doesNotMatch(html, /合成字幕|原片不含文字|字幕样式|<dl|dh-result-card/);
    assert.match(human(data), /下载原片[\s\S]*合成字幕/);
    assert.match(human({ ...data, captionMode: 'fallback' }), /重试合成/);
    assert.equal(human({ discussion: true }), '');
});

test('ordinary plugin files share the chat file card while mixed results keep image and video previews', () => {
    const document = { ...file(201, 'document'), filename: '项目规划.docx', byteSize: 1024, status: 'READY' };
    const markup = tasks([], { text: JSON.stringify({ data: { text: '已生成。', files: [document, document, file(202)] } }) });
    assert.match(markup, /项目规划.docx/);
    assert.match(markup, /下载 项目规划.docx/);
    assert.match(markup, /<img/);
    assert.equal((markup.match(/class="chat-file"/g) ?? []).length, 1);
    assert.doesNotMatch(markup, /artifactId/);
    assert.match(tasks([], { text: '正在准备', streaming: true, generatingFile: true }), /正在生成文件/);
    assert.doesNotMatch(tasks([], { text: '已完成', generatingFile: true }), /正在生成文件/);
});
