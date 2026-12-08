import metadata from '../package.json';
import agentSkills from "./agent-skills.json";
import { homeContent } from "./home";
import {
    AuditOutlined,
    BuildOutlined,
    CalculatorOutlined,
    FileSearchOutlined,
} from "@ant-design/icons";
import type { WorkspaceModule } from "@agentstart/sdk/modules";
const load = () => import("./WorkflowPage");
export default {
    id: metadata.agentstart.id,
    applicationGroup: { label: "图纸制造" },
    homeContent,
    agentSkills,
    pages: [
        {
            id: "cad-extract",
            path: "/engineering",
            label: "图纸制造智能体",
            description: "与 AI 协作完成图纸复核、工艺与报价",
            home: { order: 110 },
            icon: <FileSearchOutlined />,
            menu: false,
            application: {
                cover: homeContent.items[0]?.image,
                category: "工程技术",
                summary:
                    "通过对话联动图纸标注，复核特征、审核工艺并迭代报价版本。",
                tags: ["CAD", "SolidWorks", "图纸"],
            },
            load,
        },
        {
            id: "cad-quote",
            path: "/engineering/quote",
            label: "智能加工报价",
            description: "材料、工时与批量成本计算",
            home: { order: 110 },
            icon: <CalculatorOutlined />,
            menu: false,
            application: {
                cover: homeContent.items[0]?.image,
                category: "工程技术",
                summary:
                    "调整材料、批量、加工费率与目标毛利，生成可下载报价草稿。",
                tags: ["报价", "成本", "机加工"],
            },
            load,
        },
        {
            id: "cad-process",
            path: "/engineering/process",
            label: "加工工艺规划",
            description: "特征驱动的示例工序草案",
            home: { order: 110 },
            icon: <BuildOutlined />,
            menu: false,
            application: {
                cover: homeContent.items[0]?.image,
                category: "工程技术",
                summary: "从图纸特征查看下料、装夹、加工、检验的工艺草案。",
                tags: ["工艺", "CAPP", "生产"],
            },
            load,
        },
        {
            id: "cad-bom",
            path: "/engineering/bom",
            label: "装配 BOM 核对",
            description: "示例装配结构与用量核算",
            home: { order: 110 },
            icon: <AuditOutlined />,
            menu: false,
            application: {
                cover: homeContent.items[0]?.image,
                category: "工程技术",
                summary:
                    "查看示例装配的零件、标准件与材料清单，按批量展开用量。",
                tags: ["BOM", "SolidWorks", "装配"],
            },
            load: () => import("./BomPage"),
        },
    ],
} satisfies WorkspaceModule;
