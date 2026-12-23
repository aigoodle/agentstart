import assert from 'node:assert/strict';
import { test } from 'node:test';
import { mkdtemp, readFile, rm, writeFile, mkdir } from 'node:fs/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';
import path from 'node:path';
import ts from 'typescript';

// Execute the actual TypeScript contracts using the compiler already used by the app.
const cache = fileURLToPath(new URL('../node_modules/.tmp/', import.meta.url));
await mkdir(cache, { recursive: true });
const temp = await mkdtemp(path.join(cache, 'workspace-tests-'));
let registry, navigation, home, menus, agentSkills;
try {
  for (const name of ['modules', 'navigation', 'home-content', 'application-menu', 'agent-skills']) {
    const source = await readFile(new URL(`../packages/sdk/src/${name}.ts`, import.meta.url), 'utf8');
    const result = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023 } });
    await writeFile(path.join(temp, `${name}.mjs`), result.outputText);
  }
  registry = await import(pathToFileURL(path.join(temp, 'modules.mjs')));
  navigation = await import(pathToFileURL(path.join(temp, 'navigation.mjs')));
  home = await import(pathToFileURL(path.join(temp, 'home-content.mjs')));
  menus = await import(pathToFileURL(path.join(temp, 'application-menu.mjs')));
  agentSkills = await import(pathToFileURL(path.join(temp, 'agent-skills.mjs')));
} finally { await rm(temp, { recursive: true, force: true }); }

const page = (id, extra = {}) => ({ id, path: `/${id}`, label: id, description: '', icon: null,
  load: async () => ({ default: () => null }), ...extra });
const module = (id, extra = {}) => ({ id, pages: [page(id)], ...extra });

test('a new business module can contribute multiple pages without shell changes', () => {
  const result = registry.createModuleRegistry([
    module('home'), module('mes', { pages: [page('orders', { path: '/mes/orders' }), page('reporting', { path: '/mes/reporting' })] }),
    module('chat', { pages: [page('chat', { menu: false })] }),
  ]);
  assert.deepEqual(result.navigation.map(item => item.id), ['home', 'orders', 'reporting']);
  assert.equal(result.findPath('/mes/orders').moduleId, 'mes');
  assert.equal(result.findPage('reporting').path, '/mes/reporting');
  assert.equal(result.findPath('/unknown'), undefined);
});

test('conflicting module IDs, page IDs and paths fail during assembly', () => {
  assert.throws(() => registry.createModuleRegistry([module('mes'), module('mes')]), /module/);
  assert.throws(() => registry.createModuleRegistry([module('mes'), module('erp', { pages: [page('mes')] })]), /page/);
  assert.throws(() => registry.createModuleRegistry([module('mes'), module('erp', { pages: [page('orders', { path: '/mes' })] })]), /path/);
  assert.throws(() => registry.createModuleRegistry([module('mes', { pages: [page('mes', { path: '/mes?tenant=1' })] })]), /path/);
});

test('missing and circular dependencies fail before loading any page', () => {
  assert.throws(() => registry.createModuleRegistry([module('mes', { dependsOn: ['missing'] })]), /Unknown/);
  assert.throws(() => registry.createModuleRegistry([
    module('mes', { dependsOn: ['erp'] }), module('erp', { dependsOn: ['mes'] }),
  ]), /Circular/);
  assert.doesNotThrow(() => registry.createModuleRegistry([
    module('mes', { dependsOn: ['erp'] }), module('erp'),
  ]));
});

test('navigation preserves encoded filter values and supports empty and unknown locations', () => {
  const hash = navigation.pageHash('/tasks', { project: '车间 A&/1', q: '排程? #+', empty: '' });
  const location = navigation.readWorkspaceLocation(hash);
  assert.equal(location.path, '/tasks');
  assert.equal(location.search.get('project'), '车间 A&/1');
  assert.equal(location.search.get('q'), '排程? #+');
  assert.equal(location.search.has('empty'), false);
  assert.equal(navigation.readWorkspaceLocation('').path, '/home');
  assert.equal(navigation.readWorkspaceLocation('#/unknown').path, '/unknown');
});


test('home shortcuts and templates are contributed only by installed modules', () => {
  const template = { key: 'sample', title: 'sample' };
  const result = registry.createModuleRegistry([
    module('home'),
    module('erp', { pages: [page('orders', { home: { order: 20 } }), page('internal')] }),
    module('skills', { templates: [template], pages: [page('skills', { home: { order: 10 } })] }),
  ]);
  assert.deepEqual(result.homeEntries.map(item => item.id), ['skills', 'orders']);
  assert.equal(result.homeEntries[1].moduleId, 'erp');
  assert.deepEqual(result.templates, [template]);
  const slim = registry.createModuleRegistry([module('home')]);
  assert.deepEqual(slim.homeEntries, []);
  assert.deepEqual(slim.templates, []);
});


test('home JSON resolves local assets and validates API-compatible data', () => {
  const raw = { categories: [{ id: 'avatar', label: '数字人' }], banners: [{ id: 'hero', title: '品牌故事', description: '描述', image: 'cover', pageId: 'studio', search: { prompt: '雪山&木屋', ratio: '9:16' } }],
    items: [{ id: 'host', title: '主持人', description: '描述', image: 'https://example.com/host.webp', pageId: 'studio', category: 'avatar', recommended: true }] };
  const content = home.defineHomeContent(raw, { cover: '/chat/assets/cover.png' });
  assert.equal(content.banners[0].image, '/chat/assets/cover.png');
  const inline = 'data:image/webp;base64,UklGRg==';
  assert.equal(home.defineHomeContent(raw, { cover: inline }).banners[0].image, inline);
  const office = 'data:image/svg+xml,%3csvg%3e%3c/svg%3e';
  assert.equal(home.defineHomeContent(raw, { cover: office }).banners[0].image, office);
  assert.throws(() => home.defineHomeContent({ banners: [{ ...raw.banners[0], image: office }] }), /image asset/);
  assert.throws(() => home.defineHomeContent({ banners: [{ ...raw.banners[0], image: inline }] }), /image asset/);
  assert.throws(() => home.defineHomeContent(raw, { cover: 'data:text/html;base64,AA==' }), /image asset/);
  assert.equal(content.banners[0].search.prompt, '雪山&木屋');
  assert.equal(content.items[0].category, 'avatar');
  assert.deepEqual(content.recommendations, []);
  assert.throws(() => home.defineHomeContent(raw), /image asset/);
  assert.throws(() => home.defineHomeContent({ items: [{ ...raw.items[0], category: 'other' }] }), /category/);
  assert.throws(() => home.defineHomeContent({ categories: raw.categories, items: [{ ...raw.items[0], recommended: 'yes' }] }), /recommended/);
  assert.throws(() => home.defineHomeContent({ recommendations: [{ id: 'bad', pageId: 'studio', order: Infinity }] }), /order/);
  assert.throws(() => home.defineHomeContent({ categories: raw.categories, items: [raw.items[0], raw.items[0]] }), /Duplicate/);
  assert.throws(() => home.defineHomeContent({ categories: raw.categories, items: [{ ...raw.items[0], image: 'javascript:alert(1)' }] }), /image asset/);
});

test('catalog filters omitted modules, missing pages, cross-module targets and scopes IDs', () => {
  const pages = [ { ...page('studio'), moduleId: 'studio' }, { ...page('erp'), moduleId: 'erp' } ];
  const content = recommendations => home.defineHomeContent({ recommendations });
  const sources = [
    { moduleId: 'studio', content: content([{ id: 'main', pageId: 'studio', order: 20 }, { id: 'stale', pageId: 'missing' }, { id: 'cross', pageId: 'erp' }]) },
    { moduleId: 'erp', content: content([{ id: 'main', pageId: 'erp', order: 10 }]) },
    { moduleId: 'omitted', content: content([{ id: 'main', pageId: 'studio' }]) },
  ];
  const result = home.createHomeCatalog(pages, sources);
  assert.deepEqual(result.recommendations.map(item => item.id), ['erp:main', 'studio:main']);
  assert.equal(result.recommendations[0].page.label, 'erp');
  assert.equal(home.createHomeCatalog(pages.slice(1), sources).recommendations.length, 1);
  assert.equal(home.createHomeCatalog([], sources).recommendations.length, 0);
});


test('home categories are module registered, extensible, deduplicated and removed with modules', () => {
  const sample = (id, category) => ({ id, pageId: id, title: id, description: id, image: '/cover.png', category, recommended: true });
  const sources = [
    { moduleId: 'audio', content: home.defineHomeContent({
      categories: [{ id: 'picks', label: '本周精选', order: 0, filter: 'recommended' }, { id: 'audio', label: '声音创作', order: 10 }, { id: 'empty', label: '空分类' }],
      items: [sample('voice', 'audio')],
    }) },
    { moduleId: 'other', content: home.defineHomeContent({ categories: [{ id: 'audio', label: '声音创作', order: 10 }], items: [sample('sound', 'audio')] }) },
  ];
  const pages = [{ ...page('voice'), moduleId: 'audio' }, { ...page('sound'), moduleId: 'other' }];
  assert.deepEqual(home.createHomeCatalog(pages, sources).categories.map(item => item.label), ['本周精选', '声音创作']);
  assert.deepEqual(home.createHomeCatalog(pages.slice(1), sources).categories.map(item => item.label), ['声音创作']);
  assert.deepEqual(home.createHomeCatalog([], sources).categories, []);
  assert.throws(() => home.defineHomeContent({ categories: [{ id: 'bad id', label: 'bad' }] }), /category/);
  assert.throws(() => home.defineHomeContent({ items: [sample('voice', 'undeclared')] }), /category/);
});

test('application menus keep insertion order, restore query state, and do not duplicate reopened pages', () => {
  let opened = menus.openApplicationMenu([], 'erp', { view: 'inventory' });
  opened = menus.openApplicationMenu(opened, 'video', { ratio: '9:16' });
  assert.equal(menus.openApplicationMenu(opened, 'erp', { view: 'inventory' }), opened);
  opened = menus.openApplicationMenu(opened, 'erp', { view: 'orders' });
  assert.deepEqual(opened.map(item => item.id), ['erp', 'video']);
  assert.equal(opened[0].search.view, 'orders');
  assert.equal(menus.closeApplicationMenu(opened, 'erp').next.id, 'video');
  assert.equal(menus.closeApplicationMenu(opened, 'video').next.id, 'erp');
  const closed = menus.closeApplicationMenu(opened, 'video').remaining;
  assert.equal(menus.closeApplicationMenu(closed, 'erp').next, undefined);
  assert.deepEqual(menus.closeApplicationMenu(closed, 'erp').remaining, []);
  assert.equal(menus.openApplicationMenu(closed, 'video', {}).length, 2);
});

test('task recommendations and starter plans remain module-owned and validated', () => {
  const content = home.defineHomeContent({ recommendations: [{ id: 'erp', pageId: 'erp', taskOrder: 10 }],
    starters: [{ id: 'stock', pageId: 'erp', title: '库存补货', description: '补货建议', prompt: '先确认库存数据，再整理补货方案。', order: 5 }] });
  const sources = [{ moduleId: 'erp', content }];
  const catalog = home.createHomeCatalog([{ ...page('erp'), moduleId: 'erp' }], sources);
  assert.equal(catalog.recommendations[0].taskOrder, 10);
  assert.equal(catalog.starters[0].prompt, '先确认库存数据，再整理补货方案。');
  assert.equal(catalog.starters[0].page.id, 'erp');
  assert.deepEqual(home.createHomeCatalog([], sources).starters, []);
  assert.throws(() => home.defineHomeContent({ recommendations: [{ id: 'erp', pageId: 'erp', taskOrder: 'first' }] }), /order/);
  assert.throws(() => home.defineHomeContent({ starters: [{ id: 'bad', pageId: 'erp', title: 'bad', description: 'bad', prompt: '' }] }), /prompt/);
});

test('creation modes are module owned, ordered and absent when excluded', () => {
  const mode = (id, pageId, order) => ({ id, pageId, order, label: id, defaults: { ratio: '9:16' }, buildSearch: ({ draft, values }) => ({ prompt: draft, ...values }), toolbar: async () => ({ default: () => null }) });
  const video = module('video', { creationModes: [mode('video-create', 'video', 20)] });
  const avatar = module('avatar', { creationModes: [mode('avatar-create', 'avatar', 10)] });
  const result = registry.createModuleRegistry([video, avatar]);
  assert.deepEqual(result.creationModes.map(m => m.id), ['avatar-create', 'video-create']);
  assert.equal(result.creationModes[0].moduleId, 'avatar');
  assert.deepEqual(result.creationModes[1].buildSearch({ draft: '镜头推进', values: { ratio: '16:9' } }), { prompt: '镜头推进', ratio: '16:9' });
  assert.deepEqual(registry.createModuleRegistry([video]).creationModes.map(m => m.id), ['video-create']);
  assert.throws(() => registry.createModuleRegistry([module('bad', { creationModes: [mode('agent', 'bad')] })]), /reserved/);
  assert.throws(() => registry.createModuleRegistry([module('bad', { creationModes: [mode('external', 'video')] }), video]), /belong/);
  assert.throws(() => registry.createModuleRegistry([video, module('other', { creationModes: [mode('video-create', 'other')] })]), /Duplicate/);
});


test('Agent skills are module scoped, validated and removed with their module', () => {
  const skill = { id: 'schedule', title: '排产', description: '有限产能排产', category: '生产', instructions: '先核对资源约束', inputHint: '提供交期与设备', pageId: 'mes' };
  const mes = module('mes', { agentSkills: [skill] });
  const aps = module('aps', { agentSkills: [{ ...skill, pageId: 'aps' }] });
  const result = registry.createModuleRegistry([mes, aps]);
  assert.deepEqual(result.agentSkills.map(s => s.key), ['aps:schedule', 'mes:schedule']);
  assert.equal(registry.createModuleRegistry([aps]).agentSkills.some(s => s.moduleId === 'mes'), false);
  assert.throws(() => registry.createModuleRegistry([module('mes', { agentSkills: [skill, skill] })]), /duplicate/);
  assert.throws(() => registry.createModuleRegistry([module('mes', { agentSkills: [{ ...skill, pageId: 'aps' }] }), aps]), /belong/);
  assert.throws(() => registry.createModuleRegistry([module('mes', { agentSkills: [{ ...skill, instructions: ' ' }] })]), /Incomplete/);
});

test('Agent request context includes only selected installed skills and keeps user text separate', () => {
  const catalog = registry.createModuleRegistry([module('mes', { agentSkills: [
    { id: 'report', title: '报工', description: '核对数量', category: '执行', instructions: '核对数量但不自动提交', inputHint: '提供工单', pageId: 'mes' },
    { id: 'quality', title: '质检', description: '核对公差', category: '质量', instructions: '根据公差判定', inputHint: '提供测量', pageId: 'mes' },
  ] })]).agentSkills;
  const input = agentSkills.buildSkillInputs(catalog, ['mes:report', 'mes:report', 'disabled:unknown']);
  assert.deepEqual(input.selected_skills, [{ id: 'mes:report', module_id: 'mes', title: '报工', instructions: '核对数量但不自动提交', input_hint: '提供工单' }]);
  assert.deepEqual(agentSkills.buildSkillInputs(catalog, []).selected_skills, []);
  assert.deepEqual(agentSkills.buildSkillInputs([], ['mes:report']).selected_skills, []);
});

test('one module contributes one application group with all function pages', () => {
  const result = registry.createModuleRegistry([
    module('studio', { applicationGroup: { label: '创作工作室' }, pages: [page('image'), page('video')] }),
    module('chat', { pages: [page('chat', { menu: false }), page('task-record', { menu: false })] }),
  ]);
  assert.deepEqual(result.applicationGroups.map(group => group.label), ['创作工作室']);
  assert.deepEqual(result.applicationGroups[0].pages.map(page => page.id), ['image', 'video']);
  assert.deepEqual(registry.createModuleRegistry([module('chat')]).applicationGroups, []);
});

test('same-page functions register independent submenu routes within their application', () => {
  const functions = [{ id: 'overview', label: '概览', pageId: 'erp', search: {} }, { id: 'stock', label: '库存', pageId: 'erp', search: { view: 'inventory' } }];
  const erp = module('erp', { applicationGroup: { label: 'ERP', functions } });
  const result = registry.createModuleRegistry([erp]);
  assert.equal(result.applicationGroups.length, 1);
  assert.deepEqual(result.applicationGroups[0].functions, functions);
  assert.throws(() => registry.createModuleRegistry([module('erp', { applicationGroup: { label: 'ERP', functions: [...functions, functions[0]] } })]), /Invalid application function/);
  assert.throws(() => registry.createModuleRegistry([module('erp', { applicationGroup: { label: 'ERP', functions: [{ ...functions[0], pageId: 'mes' }] } }), module('mes')]), /Invalid application function/);
});

test('conversation components are namespaced, lazy, module owned and pruned with their module', () => {
  let loaded = false;
  const extension = { id: 'creation', pageIds: ['studio'], load: async () => { loaded = true; return {}; } };
  const studio = module('studio', { conversations: [extension] });
  const result = registry.createModuleRegistry([studio]);
  assert.equal(loaded, false);
  assert.equal(result.conversations[0].key, 'studio:creation');
  assert.deepEqual(registry.createModuleRegistry([module('chat')]).conversations, []);
  assert.throws(() => registry.createModuleRegistry([module('studio', { conversations: [{ ...extension, pageIds: ['erp'] }] }), module('erp')]), /Invalid conversation/);
  assert.throws(() => registry.createModuleRegistry([module('studio', { conversations: [extension, extension] })]), /Invalid conversation/);
});

test('product view overrides preserve original URLs, metadata and unselected modules', () => {
  const original = module('home');
  const load = async () => ({ default: () => 'customer' });
  const applied = registry.overrideWorkspacePages([original], { home: load, disabled: load });
  const runtime = registry.createModuleRegistry(applied);
  assert.equal(runtime.findPath('/home').load, load);
  assert.equal(runtime.findPage('disabled'), undefined);
  assert.notEqual(original.pages[0].load, load);
  assert.equal(runtime.findPage('home').label, original.pages[0].label);
});
