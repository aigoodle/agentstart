import test, { after } from 'node:test';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import { mkdtemp, mkdir, readFile, rm, writeFile } from 'node:fs/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';
import path from 'node:path';
import ts from 'typescript';
import React from 'react';
import { renderToStaticMarkup } from 'react-dom/server';

// Both frontends share the repository's installed DOM test runtime, without shipping it to chat.
const vueRequire = createRequire(new URL('../../vue-agentstart/package.json', import.meta.url));
const { Window } = await import(pathToFileURL(vueRequire.resolve('happy-dom')));
const window = new Window();
const require = createRequire(import.meta.url);
const markdownRequire = createRequire(require.resolve('@ant-design/x-markdown/package.json'));
// Bind the real sanitizer to a DOM without changing node:test's process environment.
const DOMPurify = markdownRequire('dompurify');
Object.assign(DOMPurify, DOMPurify(window));
require.extensions['.css'] = () => {};
const Parser = require('@ant-design/x-markdown/lib/XMarkdown/core/Parser').default;
const Renderer = require('@ant-design/x-markdown/lib/XMarkdown/core/Renderer').default;
const root = fileURLToPath(new URL('../', import.meta.url));
await mkdir(path.join(root, 'node_modules/.tmp'), { recursive: true });
const temp = await mkdtemp(path.join(root, 'node_modules/.tmp/html-image-'));
const uiRequire = createRequire(new URL('../packages/ui/package.json', import.meta.url));
for (const [sourceFile, output] of [['filePreview.ts', 'filePreview.mjs'], ['fileCards.ts', 'fileCards.mjs'], ['ChatFileCard.tsx', 'ChatFileCard.mjs'],
  ['MediaResult.tsx', 'result.mjs'], ['ArtifactMediaViews.tsx', 'views.mjs'], ['ArtifactMedia.ts', 'media.mjs']]) {
  const source = (await readFile(path.join(root, 'packages/ui/src', sourceFile), 'utf8'))
    .replace("import { useArtifactUrl } from '@agentstart/client/useArtifactUrl';", 'const useArtifactUrl = src => ({url: src});')
    .replace("'htmlparser2'", JSON.stringify(pathToFileURL(uiRequire.resolve('htmlparser2')).href))
    .replaceAll(/'\.\/(filePreview|fileCards|ChatFileCard)'/g, "'./$1.mjs'")
    .replaceAll("'./ArtifactMediaViews'",  "'./views.mjs'")
    .replaceAll("'./MediaResult'", "'./result.mjs'")
    .replace("'@agentstart/client/artifacts'", "'./artifacts.mjs'");
  await writeFile(path.join(temp, output), ts.transpileModule(source, { compilerOptions: {
    module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023, jsx: ts.JsxEmit.ReactJSX,
  } }).outputText);
}
await writeFile(path.join(temp, 'artifacts.mjs'), ts.transpileModule(
  (await readFile(path.join(root, 'packages/client/src/artifacts.ts'), 'utf8'))
    .replace("import { getHostAuthHeaders } from './host-session-storage';", 'const getHostAuthHeaders = () => ({ Authorization: "Bearer test" });'),
  { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023 } },
).outputText);
const { ARTIFACT_MEDIA_COMPONENTS, ArtifactHtmlImage, artifactMessageMarkdown } = await import(pathToFileURL(path.join(temp, 'media.mjs')));
after(async () => {
  await rm(temp, { recursive: true, force: true });
  await window.happyDOM.abort();
});
const reference = '/agent-start/artifacts/' + 'a'.repeat(64) + '/content';
function render(content) {
  const options = { components: ARTIFACT_MEDIA_COMPONENTS };
  return renderToStaticMarkup(new Renderer(options).render(new Parser(options).parse(content)));
}

test('real XMarkdown parser maps an HTML image to the preview and download component', () => {
  const output = render(`生成完成。\n\n<agent-image src="${reference}" alt="猫咪 &amp; 花" title="作品预览"></agent-image>\n\n可继续调整。`);
  assert.match(output, /artifact-html-image/);
  assert.match(output, new RegExp(`src="${reference}"`));
  assert.match(output, /alt="猫咪 &amp; 花"/);
  assert.match(output, /title="作品预览"/);
  assert.match(output, /下载图片/);
  assert.match(output, /可继续调整/);
  assert.doesNotMatch(output, /<agent-image/);
});

test('HTML entities in URL attributes are decoded once before reaching the image', () => {
  const seen = [];
  const options = { components: { ...ARTIFACT_MEDIA_COMPONENTS, 'agent-image': props => {
    seen.push(props);
    return React.createElement(ArtifactHtmlImage, props);
  } } };
  const source = '<agent-image src="https://images.example.com/a.png?width=2048&amp;style=soft%20light" alt="a &quot;cat&quot;"></agent-image>';
  renderToStaticMarkup(new Renderer(options).render(new Parser(options).parse(source)));
  assert.equal(seen[0].src, 'https://images.example.com/a.png?width=2048&style=soft%20light');
  assert.equal(seen[0].alt, 'a "cat"');
  assert.equal(seen[0].streamStatus, 'done');
});

test('streaming open tags wait for their closing tag before resolving an image', () => {
  const opening = `<agent-image src="${reference}" alt="生成的图片">`;
  const pending = render(opening);
  assert.match(pending, /role="status"/);
  assert.match(pending, /图片加载中/);
  assert.doesNotMatch(pending, /<img/);
  assert.match(render(opening + '</agent-image>'), /<img/);
});

test('the declarative HTML component ignores event, style, and nested content attributes', () => {
  const output = renderToStaticMarkup(React.createElement(ArtifactHtmlImage, {
    src: 'https://images.example.com/a.png', alt: 'safe', streamStatus: 'done',
    onClick: () => {}, onerror: 'alert(1)', style: { position: 'fixed' },
    children: React.createElement('script', null, 'untrusted payload'),
  }));
  assert.match(output, /<img/);
  assert.doesNotMatch(output, /onclick|onerror|position:fixed|untrusted payload|<script/i);
  for (const src of ['javascript:alert(1)', 'data:text/html,hello', '//untrusted.example/image.png']) {
    assert.equal(renderToStaticMarkup(React.createElement(ArtifactHtmlImage, { src })), '');
  }
  assert.doesNotMatch(render(`<agent-image src="javascript:alert(1)" onerror="alert(1)"></agent-image>`), /<img|onerror/);
});

test('multiple HTML images and existing Markdown images retain their separate components', () => {
  const output = render(`<agent-image src="${reference}" alt="第一张"></agent-image>\n\n<agent-image src="https://images.example.com/second.png" alt="第二张"></agent-image>\n\n![旧消息图片](https://images.example.com/legacy.png)`);
  assert.equal((output.match(/class="artifact-html-image"/g) || []).length, 2);
  assert.equal((output.match(/class="artifact-markdown-image"/g) || []).length, 1);
  assert.match(output, /alt="旧消息图片"/);
});

test('all chat surfaces use the same extensible media component registry', async () => {
  for (const name of ['bubbles.tsx', 'Copilot.tsx', 'HumanInput.tsx']) {
    const source = await readFile(path.join(root, 'packages/chat/src', name), 'utf8');
    assert.match(source, /\.\.\.ARTIFACT_MEDIA_COMPONENTS/);
  }
});

test('compact result JSON displays a real image while retaining compact stored content', () => {
 const url='https://as-cos.igoodidea.com/artifacts/text2image/2026-12-10/example.png';
 const content=JSON.stringify({text:'已生成 1 张图片。',files:[{artifactId:'a'.repeat(64),kind:'image',url}]});
 const markup=render(artifactMessageMarkdown(content));
 assert.match(markup,/artifact-markdown-image/);assert.ok(markup.includes(url));assert.ok(markup.includes('已生成 1 张图片。'));
 assert.ok(!markup.includes('artifactId'));assert.equal(artifactMessageMarkdown('普通回答'),'普通回答');
});

test('archived videos play inline with controls and download, unsafe sources are ignored', () => {
 const content = JSON.stringify({files:[{artifactId:'123',kind:'video',url:'/agent-start/artifacts/123/content'}]});
 const markup = render(artifactMessageMarkdown(content));
 assert.match(markup, /<video[^>]*controls/);
 assert.match(markup, /下载视频/);
 assert.doesNotMatch(render('<agent-video src="javascript:alert(1)"></agent-video>'), /<video/);
});

const refId = '66b0c2e1-039a-4ee3-9719-feaf4fb6eb1a';
const { businessCardData, staticPreview } = await import(pathToFileURL(path.join(temp, 'filePreview.mjs')));
const { getChatFile, chatFileVersions, readArtifactSource } = await import(pathToFileURL(path.join(temp, 'artifacts.mjs')));

test('chat files wait for explicit close, ignore untrusted links, and do not embed HTML in the bubble', () => {
  const tag = `<agent-file data-ref-id="${refId}" data-version="2" data-size="2048" title="招生简章.html"
    src="https://example.com/untrusted" data-renderer="script" onclick="alert() ">`;
  const waiting = render(tag);
  assert.match(waiting, /正在生成文件/);
  assert.doesNotMatch(waiting, /<button/);
  const ready = render(tag + '<img src="https://example.com/inside"></agent-file>');
  assert.match(ready, /招生简章.html/);
  assert.match(ready, /版本 2/);
  assert.match(ready, /2.0 KB/);
  assert.match(ready, /下载 招生简章.html/);
  assert.doesNotMatch(ready, /iframe|https:|<img|onclick|agent-file|ref-id|<script/i);
  assert.match(render('<agent-file data-ref-id="123" title="x"></agent-file>'), /引用无效/);
});
test('business cards parse JSON in the value or body and preserve only inert tag data', () => {
  const card = businessCardData(`<build-panel title="草案" action="apply" onclick="run()" value='{"kind":"plan","summary":"一期 &amp; 二期"}'>明日启动</build-panel>`, 'build-panel');
  assert.deepEqual(card, { attributes: { title: '草案' }, text: '明日启动', value: { kind: 'plan', summary: '一期 & 二期' } });
  assert.deepEqual(businessCardData('<build-panel>{"name":"草案"}</build-panel>', 'build-panel').value, { name: '草案' });
  assert.deepEqual(businessCardData('<student-card name="陈老师">班主任</student-card>', 'student-card').attributes, { name: '陈老师' });
  assert.equal(businessCardData('<student-card></student-card>', 'build-panel'), undefined);
});
test('the static document is isolated, with no navigation or active content', () => {
  const html = staticPreview(`<html><head><base href="https://example.com"><meta http-equiv="refresh" content="0;url=https://example.com">
    <style>h1{color:red}</style></head><body><script>alert(1)</script><h1 onclick="alert()">年度报告</h1>
    <iframe src="https://example.com"></iframe><form action="/send"><input></form>
    <a href="/go">详情</a><img src="https://example.com/remote"><img src="data:image/png;base64,CA==">
    <svg><a href="/go">跳转</a></svg></body></html>`);
  assert.match(html, /default-src 'none'/);
  assert.match(html, /<style>h1\{color:red\}<\/style>/);
  assert.match(html, /<h1>年度报告<\/h1>/);
  assert.match(html, /<img src="data:image\/png;base64,CA==">/);
  assert.doesNotMatch(html, /<script|<form|<svg|<iframe|<base|<a |onclick|https:|refresh|href=|alert\(/i);
});
test('only verified metadata drives authenticated reads and same-document version choices', async t => {
  const file = { refId, documentId: 'doc', version: 2, artifactId: '123', byteSize: 1024 };
  const calls = [];
  const signal = new AbortController().signal;
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    assert.equal(options.headers.Authorization, 'Bearer test');
    assert.equal(options.signal, signal);
    calls.push(url);
    if (url.endsWith('/content')) return new Response('文件内容');
    return Response.json({ code: 'ok', data: url.endsWith('/versions') ? [file, { ...file, documentId: 'other' }] : file });
  });
  await assert.rejects(getChatFile('../123'), /无效/);
  assert.equal(calls.length, 0);
  const resolved = await getChatFile(refId, signal);
  assert.deepEqual(await chatFileVersions(resolved, signal), [file]);
  assert.equal(await readArtifactSource(resolved, signal), '文件内容');
  await assert.rejects(readArtifactSource({ ...resolved, byteSize: 9 * 1024 * 1024 }, signal), /超过/);
  assert.deepEqual(calls.map(url => url.replace('/chatapi/agent-start/artifacts/', '')), ['chat/' + refId, 'chat/' + refId + '/versions', '123/content']);
  await assert.rejects(getChatFile(refId.replace('66', '44'), signal), /不匹配/);
});
test('regular chat renders small panels as inert labels and values', () => {
  const markup = render(`<build-panel title="文案" action="立即执行" value='{"kind":"plan","summary":"线下招生"}'>本周发布</build-panel>`);
  assert.match(markup, /线下招生/);
  assert.match(markup, /本周发布/);
  assert.doesNotMatch(markup, /立即执行|<button|<build-panel/);
});

test('compact business cards accept only appearance hints, never invoke a renderer from an unverified tag', async () => {
  const { FileCardAppearance, FileCardRenderers } = await import(pathToFileURL(path.join(temp, 'media.mjs')));
  const tag = `<agent-file data-ref-id="${refId}" title="入学安排" data-mime="text/html" data-renderer="build-panel"></agent-file>`;
  assert.match(render(tag), /业务卡片/);
  assert.doesNotMatch(render(tag), />HTML</);
  let invoked = false;
  const options = { components: ARTIFACT_MEDIA_COMPONENTS };
  const content = new Renderer(options).render(new Parser(options).parse(tag.replace('build-panel', 'school-calendar')));
  const markup = renderToStaticMarkup(React.createElement(FileCardAppearance.Provider, { value: {
    'school-calendar': { label: '校历', icon: 'calendar', tone: 'amber' },
  } }, React.createElement(FileCardRenderers.Provider, { value: {
    'school-calendar': () => { invoked = true; return 'untrusted'; },
  } }, content)));
  assert.equal(invoked, false);
  assert.match(markup, /校历/);
  assert.match(markup, /data-tone="amber"/);
});
