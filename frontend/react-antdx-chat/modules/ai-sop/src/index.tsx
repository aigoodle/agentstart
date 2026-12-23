import { ScanOutlined } from '@ant-design/icons';
import type { WorkspaceModule } from '@agentstart/sdk/modules';
import metadata from '../package.json';
import cover from './assets/cover.svg';

const id = metadata.agentstart.id;
export default {
    id,
    applicationGroup: {
        label: 'AI SOP',
        functions: [
            { id: 'steps', label: '视频拆解', pageId: id, search: {} },
            { id: 'training', label: '素材与训练', pageId: id, search: { view: 'training' } },
            { id: 'terminal', label: '终端检测', pageId: id, search: { view: 'terminal' } },
        ],
    },
    pages: [
        {
            id,
            path: '/ai-sop',
            label: 'AI SOP',
            icon: <ScanOutlined />,
            menu: false,
            description: '从作业视频生成标准流程，复核标注并演练终端检测。',
            application: {
                cover,
                category: '制造运营',
                summary: '拆解作业视频，制作 YOLO 训练素材，演练漏步、错序和超时检测。',
                tags: ['SOP', '标准作业', '流程检测', '视频', 'YOLO'],
            },
            load: () => import('./Page'),
        },
    ],
    homeContent: {
        banners: [],
        categories: [],
        items: [],
        recommendations: [{ id, pageId: id, order: 55, taskOrder: 60 }],
        starters: [
            {
                id: 'review',
                pageId: id,
                title: '作业流程复核',
                description: '检查步骤顺序与可观察的判定标准。',
                prompt: '请根据我提供的作业步骤整理 SOP，标明每步的检测目标、判定条件和异常处理。',
                order: 65,
            },
        ],
    },
    agentSkills: [
        {
            id: 'sop-review',
            title: 'SOP 作业复核',
            category: '制造运营',
            pageId: id,
            description: '把作业记录转成可复核的步骤、视觉目标和异常处置建议。',
            instructions:
                '依据用户提供的步骤或导出的流程 JSON，逐项核对时间边界、目标、顺序与判定条件。区分画面可见证据与需要工装或传感器验证的要求，标出缺失信息。不得声称已经训练或下发模型。',
            inputHint: '提供工位、工序描述或 AI SOP 导出的流程 JSON。',
        },
    ],
} satisfies WorkspaceModule;
