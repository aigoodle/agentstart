import { describeStudio } from './submission';
import { createMessageData } from '@agentstart/sdk/submission';
import metadata from '../package.json';
import agentSkills from "./agent-skills.json";
import { homeContent } from "./home";
import {
    CameraOutlined,
    BlockOutlined,
    FileImageOutlined,
    PictureOutlined,
    PlaySquareOutlined,
    ScissorOutlined,
    VideoCameraOutlined,
} from "@ant-design/icons";
import type { WorkspaceModule } from "@agentstart/sdk/modules";
import { scenarios, studioGroups, buildStudioSnapshot, buildStudioSearch, studioCreationDefaults, studioTaskType, studioTarget } from "./model";
import whale from './assets/whale.webp';
const icons = [
    <PictureOutlined />,
    <FileImageOutlined />,
    <CameraOutlined />,
    <VideoCameraOutlined />,
    <PlaySquareOutlined />,
    <ScissorOutlined />,
    <BlockOutlined />,
];
export default {
    id: metadata.agentstart.id,
    applicationGroup: { label: "创作工作室", functions: studioGroups },
    homeContent,
    agentSkills,
    conversations: [{
        id: 'creation', pageIds: scenarios.map(item => item.id),
        invocationTarget: studioTarget,
        buildSubmission: ({ data, snapshot }) => data ?? createMessageData({
            businessId: 'studio:creation', parameters: {},
            attachments: Array.isArray(snapshot.attachments) ? snapshot.attachments : [],
            tags: Array.isArray(snapshot.referenceRoles) ? snapshot.referenceRoles.map((role, index) => ({
                label: `图${index + 1}`, value: role, kind: 'parameter',
            })) : undefined,
        }),
        resultTaskType: pageId => studioTaskType(scenarios.find(item => item.id === pageId)?.mode),
        load: () => import('./conversation').then(module => module.default),
    }],
    creationModes: [
        { id: 'studio-video', label: '视频生成', title: '从一个想法，到一段精彩视频', placeholder: '描述场景、人物动作、镜头与氛围…',
            icon: <VideoCameraOutlined />, order: 20, tone: 'blue', pageId: 'studio-video', actionLabel: '提交视频创作',
            conversation: { id: 'creation', buildSnapshot: ({ draft, values }) => buildStudioSnapshot('studio-video', draft, values) },
            describe: describeStudio, defaults: studioCreationDefaults('studio-video'), toolbar: () => import('./CreationToolbar'), suggestions: () => import('./CreationSuggestions'),
            buildSearch: ({ draft, values }) => buildStudioSearch('studio-video', draft, values) },
        { id: 'studio-image', label: '图片生成', title: '让脑海中的画面，成为作品', placeholder: '描述你想创作的画面、主体、构图与风格…',
            icon: <PictureOutlined />, order: 30, tone: 'violet', pageId: 'studio', actionLabel: '提交图片创作',
            conversation: { id: 'creation', buildSnapshot: ({ draft, values }) => buildStudioSnapshot('studio', draft, values) },
            describe: describeStudio, defaults: {}, suggestions: () => import('./CreationSuggestions'),
            buildSearch: ({ draft, values }) => buildStudioSearch('studio', draft, values) },
    ],
    pages: scenarios.map((item, i) => ({
        home: { order: 80 },
        id: item.id,
        path: item.path,
        label: item.label,
        description: item.description,
        icon: icons[i],
        menu: false,
        application: {
            cover: item.id === 'studio' ? whale : homeContent.items.find(cover => cover.pageId === item.id)?.image
                ?? homeContent.banners.find(cover => cover.pageId === item.id)?.image
                ?? homeContent.banners[0]?.image,
            coverPosition: "center 30%",
            category: "内容创作",
            summary: item.description,
            tags:
                item.mode === "image"
                    ? ["文生图", "自媒体", "视觉"]
                    : item.mode === "remix"
                      ? ["视频", "改写", "参考素材"]
                      : ["视频", "分镜", "预览"],
        },
        load: () => import("./Page"),
    })),
} satisfies WorkspaceModule;
