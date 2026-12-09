import { describeDigitalHuman } from './submission';
import metadata from '../package.json';
import { UserOutlined } from '@ant-design/icons';
import type { WorkspaceModule } from '@agentstart/sdk/modules';
import agentSkills from "./agent-skills.json";
import { homeContent } from './home';
import cover from './assets/brand-presenter.png';
export default {
    id: metadata.agentstart.id,
    applicationGroup: { label: "数字人创作" },
    homeContent,
    agentSkills,
    conversations: [{ id: 'creation', pageIds: ['digital-human'], load: () => import('./conversation').then(module => module.default) }],
    creationModes: [{ id: 'digital-human', label: '数字人创作', title: '让你的表达，有声有色',
        placeholder: '输入口播文案，在编辑器中编排人物、字幕和声音…', icon: <UserOutlined />, order: 10, tone: 'rose',
        pageId: 'digital-human', actionLabel: '提交数字人创作',
        conversation: { id: 'creation', buildSnapshot: input => import('./conversation-input').then(module => module.buildSnapshot(input)) }, describe: describeDigitalHuman, defaults: { preset: 'brand', ratio: '9:16' },
        toolbar: () => import('./CreationToolbar'), suggestions: () => import('./CreationSuggestions'),
        buildSearch: ({ draft, values }) => ({ ...values, script: draft }),
    }],
    pages: [{
        id: 'digital-human', path: '/digital-human', label: '数字人创作',
        description: '角色、口播、字幕与画面，一起编排', icon: <UserOutlined />, menu: false,
        application: { category: '数字人', summary: '选择角色与模板，编排口播、字幕和画面，预览并导出创作方案。', tags: ['数字人', '口播', '字幕'], cover, coverPosition: 'center 25%' },
        load: () => import('./Page'),
    }],
} satisfies WorkspaceModule;
