import { lazy } from 'react';
import { defaultSpeaker } from './model';
import { buildSubmission, describeDigitalHuman } from './submission';
import metadata from '../package.json';
import { UserOutlined } from '@ant-design/icons';
import type { WorkspaceModule } from '@agentstart/sdk/modules';
import agentSkills from "./agent-skills.json";
import { homeContent } from './home';
import cover from './assets/brand-presenter.png';
const attachmentPanel = lazy(() => import('./ChatMediaPanel'));
export default {
    id: metadata.agentstart.id,
    applicationGroup: { label: "数字人创作" },
    homeContent,
    agentSkills,
    conversations: [{ id: 'creation', AttachmentPanel: attachmentPanel, pageIds: ['digital-human'],
        invocationTarget: () => ({ appCode: 'digital-human', retainToolbar: true }),
        resultTaskType: () => 'digital-human',
        buildSubmission, Submission: lazy(() => import('./SubmissionCard')),
        load: () => import('./conversation').then(module => module.default) }],
    creationModes: [{ id: 'digital-human', AttachmentPanel: attachmentPanel, label: '数字人创作', title: '让你的表达，有声有色',
        placeholder: '描述想拍的内容和说话语气，或选择逐字口播。生成按用量计费…', icon: <UserOutlined />, order: 10, tone: 'rose',
        pageId: 'digital-human', actionLabel: '生成数字人视频',
        conversation: { id: 'creation', buildSnapshot: input => import('./conversation-input').then(module => module.buildSnapshot(input)) }, describe: describeDigitalHuman, defaults: { preset: 'brand', ratio: '9:16', speaker: defaultSpeaker },
        toolbar: () => import('./CreationToolbar'), suggestions: () => import('./CreationSuggestions'),
        buildSearch: ({ draft, values }) => ({ ...values, videoModelId: values.videoModelId || '', script: draft }),
    }],
    pages: [{
        id: 'digital-human', path: '/digital-human', label: '数字人创作',
        description: '编排角色、口播与字幕', icon: <UserOutlined />, menu: false,
        application: { category: '数字人', summary: '选择或上传人物照片，输入文案，生成带配音的口播视频。', tags: ['数字人', '口播', '字幕'], cover, coverPosition: 'center 15%' },
        load: () => import('./Page'),
    }],
} satisfies WorkspaceModule;
