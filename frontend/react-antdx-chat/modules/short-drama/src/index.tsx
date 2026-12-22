import metadata from '../package.json';
import { PlaySquareOutlined } from '@ant-design/icons';
import type { WorkspaceModule } from '@agentstart/sdk/modules';
import { defineHomeContent } from '@agentstart/sdk/home-content';
import cover from './assets/midnight-letter.webp';
import home from './home.json';
export default {
    id: metadata.agentstart.id,
    applicationGroup: {
        label: '短剧工坊',
        functions: [
            { id: 'overview', label: '项目设定', pageId: 'short-drama', search: { tab: 'overview' } },
            { id: 'assets', label: '人物与场景', pageId: 'short-drama', search: { tab: 'assets' } },
            { id: 'episodes', label: '剧情与剧集', pageId: 'short-drama', search: { tab: 'episodes' } },
            { id: 'canvas', label: '分镜画布', pageId: 'short-drama', search: { tab: 'canvas' } },
            { id: 'production', label: '制片台', pageId: 'short-drama', search: { tab: 'production' } },
            { id: 'delivery', label: '制作交付', pageId: 'short-drama', search: { tab: 'delivery' } },
        ],
    },
    homeContent: defineHomeContent(home, { cover }),
    agentSkills: [
        {
            id: 'screenwriter',
            title: '短剧编剧与分镜规划',
            category: '短剧',
            description: '规划人物、连续剧情、分集钩子与可执行的分镜说明。',
            instructions:
                '先确认短视频或连续短剧、受众、画幅、风格和目标时长；定义人物动机、弧光、固定外观与关系；按集写开场钩子、冲突、反转、结尾悬念及剧本；拆成带场景、出镜人物、景别、运镜、动作、对白、声音与秒数的分镜。保持跨镜头人物场景一致，核对时长与叙事衔接。输出可编辑的前期制作方案，不声称视频已经生成。',
            inputHint: '提供主题、一句话故事、集数、每集时长和已有的人物设定。',
            pageId: 'short-drama',
            order: 20,
        },
    ],
    pages: [
        {
            id: 'short-drama',
            path: '/short-drama',
            label: '短剧工坊',
            description: '写剧本、编排镜头与合成短剧',
            icon: <PlaySquareOutlined />,
            menu: false,
            application: {
                category: '影视创作',
                summary: '从剧本拆出分镜，上传或生成镜头画面，预览节奏并合成带字幕的短剧。',
                tags: ['短视频', '短剧', '人物', '剧本', '分镜画布'],
                cover,
            },
            load: () => import('./Page'),
        },
    ],
} satisfies WorkspaceModule;
