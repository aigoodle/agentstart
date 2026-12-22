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
for (const [sourceFile, output] of [['MediaResult.tsx', 'result.mjs'], ['ArtifactMediaViews.tsx', 'views.mjs'], ['ArtifactMedia.ts', 'media.mjs']]) {
  const source = (await readFile(path.join(root, 'packages/ui/src', sourceFile), 'utf8'))
    .replace("import { useArtifactUrl } from '@agentstart/client/useArtifactUrl';", 'const useArtifactUrl = src => ({url: src});')
    .replaceAll("'./ArtifactMediaViews'", "'./views.mjs'")
    .replaceAll("'./MediaResult'", "'./result.mjs'")
    .replace("'@agentstart/client/artifacts'", "'./artifacts.mjs'");
  await writeFile(path.join(temp, output), ts.transpileModule(source, { compilerOptions: {
    module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023, jsx: ts.JsxEmit.ReactJSX,
  } }).outputText);
}
await writeFile(path.join(temp, 'artifacts.mjs'), ts.transpileModule(
  (await readFile(path.join(root, 'packages/client/src/artifacts.ts'), 'utf8'))
    .replace("import { getHostAuthHeaders } from './host-session-storage';", 'const getHostAuthHeaders = () => ({});'),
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
