import assert from 'node:assert/strict';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { build } from 'vite';

// Inline the portal so both the message and detail contents can be inspected without a browser.
const [{ output }] = await build({
    configFile: false, envFile: false, logLevel: 'silent',
    resolve: { conditions: ['source', 'browser', 'module'] },
    plugins: [{
        name: 'digital-human-submission-ssr',
        enforce: 'pre',
        resolveId(id) {
            if (['react', 'react/jsx-runtime'].includes(id))
                return { id: import.meta.resolve(id), external: true };
            if (id === 'antd') return '\0test-portal';
            if (id === '@ant-design/icons') return '\0test-icons';
        },
        load(id) {
            if (id === '\0test-icons') return `
                const icon = () => null;
                export { icon as RightOutlined, icon as SoundOutlined, icon as FontSizeOutlined,
                    icon as PictureOutlined, icon as VideoCameraOutlined };
            `;
            if (id === '\0test-portal') return `
                export const Modal = ({children}) => children;
                export const Image = ({alt}) => alt;
                Image.PreviewGroup = Modal;
            `;
            if (id.endsWith('/useArtifactUrl.ts')) return 'export const useArtifactUrl = src => ({ url: src });';
            if (id.endsWith('.png')) return 'export default "system.png"';
        },
        transform(code, id) {
            if (id.endsWith('/SubmissionCard.tsx')) return code + `
                export { buildSubmission } from './submission';
                export { createProject, prepareCreation } from './model';
            `;
        },
    }],
    build: { write: false, lib: {
        entry: fileURLToPath(new URL('../modules/digital-human/src/SubmissionCard.tsx', import.meta.url)),
        formats: ['es'],
    } },
});
const { default: Card, buildSubmission, createProject, prepareCreation } =
    await import('data:text/javascript;base64,' + Buffer.from(output[0].code).toString('base64'));
const render = (data, input) => renderToStaticMarkup(createElement(Card, {data, input}, '普通消息'));
const project = { ...createProject(), actorId:'custom', portraitId:'123', portraitName:'主讲人',
    script:'一起来了解冰晶的秘密。', headline:'雪为什么是白的？', actorScale:110, background:'#eef6fe', speaker:'Ethan' };

test('a submitted take keeps its own portrait, overlay, stage directions, narration and full manuscript', () => {
    const take = { ...project, direction: '讲到冰晶时微笑。' };
    const {input, snapshot} = prepareCreation(take);
    const fullScript = '第一段。' + input;
    const data = buildSubmission({input, initial:true, snapshot:{ ...snapshot, fullScript, takeIndex:1 }});
    snapshot.project.subtitle.enabled = false;
    snapshot.project.portraitId = '999';
    snapshot.project.direction = '轻轻点头。';
    assert.deepEqual(data.parameters.project, take);
    const html = render(JSON.parse(JSON.stringify(data)),input);
    for (const text of ['查看详情', '/artifacts/123/content', '主讲人', 'scale(1.1)', '#eef6fe', project.headline,
        '经典白字', '48px', '距底部 16%', '阳光男声', '第 2 段', fullScript, '表演提示词', take.direction]) assert.ok(html.includes(text), text);
    assert.doesNotMatch(html,/system.png|artifacts\/999|base64/);
    const followUp = buildSubmission({ input, initial:false, snapshot:{ ...snapshot, creationMode:'literal' } });
    assert.doesNotMatch(render(followUp, input), /表演提示词|轻轻点头/);
});

test('AI submission details display the selected style and automatic pace', () => {
    const {input, snapshot} = prepareCreation({ ...project, speaker:'ai-chat' });
    const html = render(buildSubmission({input, initial:true, snapshot}), input);
    assert.match(html, /AI · 轻松聊天/);
    assert.match(html, /AI 自动/);
    assert.doesNotMatch(html, /常速|表演提示词/);
});

test('system portraits, hidden subtitles and malformed archives do not display stale or unsafe images', () => {
    const snapshot = {project:{ ...project, actorId:'travel', customPhoto:'data:image/png;base64,AAAA',
        subtitle:{ ...project.subtitle, enabled:false }}};
    const data = buildSubmission({input:project.script, initial:true, snapshot});
    const html = render(data, project.script);
    assert.match(html, /system.png/);
    assert.match(html, /字幕已关闭/);
    assert.doesNotMatch(html, /dh-subtitle|主讲人|artifacts\/123/);
    assert.doesNotMatch(JSON.stringify(data), /base64|portraitId|portraitName/);
    for (const bad of [null, { ...project, portraitId:'https://example.invalid/photo' }, { ...project, version:2 }])
        assert.equal(render({ parameters:{project:bad} },project.script), '普通消息');
});

test('chat references retain their roles once and fresh submissions have no previous files, portrait or copy', () => {
    const input = '用这两份素材重新创作';
    const mediaInputs = [
        {kind:'image',artifactId:'456',name:'坚果.jpg',role:'product'},
        {kind:'video',artifactId:'789',name:'采访.mp4',role:'source'},
    ];
    const snapshot = {project, fromChat:true, creationMode:'fresh', fullScript:'旧稿', takeIndex:2, mediaInputs,
        references:[{kind:'image',artifactId:'999',name:'旧图'}], files:[{kind:'video',artifactId:'888'}]};
    const data = buildSubmission({ input, initial:false, snapshot, data:{businessId:'digital-human:creation',
        parameters:{mediaInputs}, attachments:[{...mediaInputs[0],filename:'坚果.jpg',mimeType:'image/jpeg',byteSize:42,
            status:'READY',url:'/agent-start/artifacts/456/content'}]} });
    const html = render(data,input);
    assert.doesNotMatch(JSON.stringify(data), /旧稿|旧图|主讲人|冰晶|portraitId|artifacts\/888/);
    assert.match(html, /创作要求/);
    assert.match(html, /商品 · 坚果.jpg/);
    assert.match(html, /原片 · 采访.mp4/);
    assert.match(html, /<video[^>]+artifacts\/789\/content/);
    assert.equal(html.match(/<figure>/g)?.length, 2);
});
