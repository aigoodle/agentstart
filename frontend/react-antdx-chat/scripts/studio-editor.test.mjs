import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { build } from 'vite';

// Use the actual editor and artifact validators with distinct stand-ins for bundled media.
const root = fileURLToPath(new URL('../modules/studio/src/', import.meta.url));
const entry = root + 'studio-test.js';
const [{ output }] = await build({
    configFile: false, envFile: false, logLevel: 'silent',
    resolve: { conditions: ['source', 'browser', 'module'] },
    plugins: [{
        name: 'studio-editor-model', enforce: 'pre',
        resolveId(id) { if (id === entry) return id; },
        load(id) {
            if (id === entry) return ['model', 'editor', 'references', 'reference-upload']
                .map(name => `export * from ${JSON.stringify(root + name + '.ts')};`).join('\n');
            if (/\.(webp|png|mp4)$/.test(id)) return `export default ${JSON.stringify(id.split('/').at(-1))}`;
        },
    }],
    build: { write: false, lib: { entry, formats: ['es'] } },
});
const studio = await import('data:text/javascript;base64,' + Buffer.from(output[0].code).toString('base64'));
const scene = id => studio.scenarios.find(scene => scene.id === id);
const frameMode = scene('studio-image-video');
const videoMode = scene('studio-video');

test('the Studio entry emits its media under the deployment base without a host public directory', async () => {
    const base = '/tenant/chat/';
    const { output } = await build({
        configFile: false, envFile: false, logLevel: 'silent', base, publicDir: false,
        build: { write: false, rolldownOptions: { input: root + 'assets.ts', preserveEntrySignatures: 'strict' } },
    });
    const entry = output.find(item => item.type === 'chunk' && item.isEntry);
    const assets = await import('data:text/javascript;base64,' + Buffer.from(entry.code).toString('base64'));
    const urls = [assets.imageAsset, assets.videoAsset(5), assets.videoAsset(10)];
    assert.equal(new Set(urls).size, 3);
    for (const url of urls) {
        assert.ok(output.some(item => item.type === 'asset' && base + item.fileName === url && item.source.length));
    }
});

test('two media groups retain all seven directly addressable scenes and distinct sample art', () => {
    assert.deepEqual(studio.studioGroups.map(item => item.pageId), ['studio', 'studio-video']);
    assert.deepEqual(studio.studioGroups.map(group => {
        assert.equal(studio.studioGroup(scene(group.pageId).mode), group.id);
        return studio.scenarios.filter(item => studio.studioGroup(item.mode) === group.id).length;
    }), [3, 4]);
    for (const item of studio.scenarios) assert.equal(studio.editorDraft(item).sample.id, item.sampleId);
    assert.equal(new Set(studio.studioReferences.map(item => item.image)).size, studio.studioReferences.length);
    assert.equal(studio.findSample('cool').id, 'citrus');
    assert.equal(studio.findSample('film').id, 'fragrance');
});

test('home links restore the chosen sample, description, aspect and first frame together', async () => {
    const home = JSON.parse(await readFile(root + 'home.json', 'utf8'));
    for (const item of home.items) {
        const mode = scene(item.pageId);
        const draft = studio.editorDraft(mode, item.search);
        assert.equal(draft.sample.image, item.image + '.webp');
        assert.equal(draft.prompt, item.search.prompt);
        assert.equal(draft.ratio, item.search.ratio);
        const preview = studio.previewFor(mode, draft);
        assert.equal(preview.url, draft.sample.image);
        if (mode === frameMode) assert.equal(draft.reference.url, preview.url);
    }
});

test('only matching video samples play, composition references use the selected image', () => {
    const clip = studio.previewFor(videoMode, studio.editorDraft(videoMode, { duration: '10' }));
    assert.equal(clip.video, true);
    assert.match(clip.url, /citrus-motion-10\.mp4$/);
    const frame = studio.editorDraft(frameMode, { sampleId: 'whale' });
    assert.equal(frame.prompt, frame.sample.motion);
    assert.equal(studio.previewFor(frameMode, frame).url, 'whale.webp');
    assert.equal(studio.previewFor(frameMode, { ...frame, reference: undefined }).url, undefined);
});

test('legacy citrus snapshots still select the bundled image and both clip lengths', () => {
    const restored = studio.editorDraft(frameMode, { sampleId: 'cool' });
    assert.equal(restored.reference.url, 'citrus-campaign.png');
    for (const duration of [5, 10]) {
        const draft = studio.editorDraft(videoMode, { sampleId: 'cool', duration });
        assert.equal(studio.previewFor(videoMode, draft).url, `citrus-motion-${duration}.mp4`);
    }
});

test('using an archived output as a first frame keeps its ID and never adopts an arbitrary URL', () => {
    const file = { kind: 'image', artifactId: '713', url: '/agent-start/artifacts/713/content' };
    const media = studio.resultMedia({ snapshot: { generated: true, mode: 'image', files: [file] } });
    const draft = studio.editorDraft(frameMode, { firstFrameId: media.artifactId, style: '胶片质感' });
    assert.equal(draft.reference.artifactId, '713');
    assert.equal(draft.reference.url, file.url);
    assert.equal(draft.style, '胶片质感');
    assert.equal(studio.editorDraft(frameMode, { firstFrameId: '../invalid' }).reference.artifactId, undefined);
    assert.equal(studio.resultMedia({ snapshot: { generated: true, mode: 'image', files: [file], imageUrl: '/other' } }).artifactId, undefined);
});

test('workspace draft isolation, file checks and local preview do not require an upload', () => {
    const workspace = [];
    const file = new File(['frame'], 'frame.webp', { type: 'image/webp' });
    assert.equal(studio.referenceError(file, false), '');
    assert.ok(studio.referenceError(file, true));
    assert.ok(studio.referenceError({ type: 'image/png', size: 20 * 1024 * 1024 + 1 }, false));
    assert.ok(studio.referenceError({ type: 'image/gif', size: 1024 }, false));
    const draft = { ...studio.editorDraft(frameMode), reference: { name: file.name, file } };
    studio.draftsFor(workspace).scenes.set(frameMode.id, draft);
    assert.equal(studio.draftsFor([]).scenes.size, 0);
    assert.equal(studio.previewFor(frameMode, studio.draftsFor(workspace).scenes.get(frameMode.id)).file, file);
});

test('batch validation is atomic, images stay ordered and an upload can be cancelled before storage', async () => {
    const files = ['portrait', 'dress', 'lighting'].map(name => new File([name], name + '.png', { type: 'image/png' }));
    const first = studio.addImages([], [files[0]]);
    assert.throws(() => studio.addImages(first, [files[1], files[0]]), /同一张/);
    assert.throws(() => studio.addImages(first, [files[1], new File([], 'empty.jpg', { type: 'image/jpeg' })]), /请选择/);
    assert.throws(() => studio.addImages(first, files), /最多使用 3 张/);
    assert.equal(first.length, 1);
    const images = studio.addImages(first, files.slice(1));
    assert.deepEqual(images.map(image => image.role), ['主体', '场景', '风格']);
    assert.deepEqual(images.map(image => image.file), files);
    const newFile = new File(['new'], 'dress-2.png', { type: 'image/png' });
    const replaced = studio.addImages(images, [newFile], 1);
    assert.deepEqual(replaced.map(image => image.file), [files[0], newFile, files[2]]);
    assert.equal(replaced[1].role, images[1].role);
    assert.throws(() => studio.addImages(images, [files[2]], 1), /同一张/);
    assert.equal(studio.addImages(images.slice(1), [files[0]])[2].role, '主体');
    for (const item of [scene('studio'), frameMode, videoMode]) {
        const draft = { ...studio.editorDraft(item), images };
        assert.equal(studio.imageReferences(draft, item).length, 3);
        assert.equal(studio.previewFor(item, draft, undefined, 1).file, files[1]);
    }
    await assert.rejects(studio.prepareImages(images, AbortSignal.abort(), () => assert.fail()), { name: 'AbortError' });
});

test('an upload replaces sample text only, and image history restores the archived roles and IDs', () => {
    for (const item of [scene('studio'), scene('studio-product'), scene('studio-cover'), frameMode, videoMode]) {
        const draft = studio.editorDraft(item);
        assert.doesNotMatch(studio.promptForUpload(item, draft), /巨鲸|柑橘|淡紫色/);
        assert.equal(studio.promptForUpload(item, { ...draft, prompt: '保持人物不变' }), '保持人物不变');
    }
    const attachments = ['71', '72', '73'].map(artifactId => ({
        artifactId, kind: 'image', url: '/agent-start/artifacts/' + artifactId + '/content',
    }));
    const values = studio.buildStudioSnapshot('studio', '换装', {
        attachments, referenceRoles: ['主体', '服饰', 'invalid'], imageSettingsExplicit: true,
    });
    const draft = studio.editorDraft(scene('studio'), values);
    assert.deepEqual(draft.images.map(image => image.artifactId), ['71', '72', '73']);
    assert.deepEqual(draft.images.map(image => image.role), ['主体', '服饰', '风格']);
    assert.equal(studio.previewFor(scene('studio'), draft, undefined, 1).url, attachments[1].url);
    assert.match(studio.buildStudioQuery(values), /图1参考主体，图2参考服饰，图3参考风格/);
    assert.doesNotMatch(studio.buildStudioQuery(values), /invalid/);
});
