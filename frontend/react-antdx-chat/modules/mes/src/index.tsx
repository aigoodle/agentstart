import metadata from '../package.json';
import cover from "./assets/cover.svg";
import agentSkills from "./agent-skills.json";
import { homeContent } from "./home";
import {
    DashboardOutlined,
    FileDoneOutlined,
    SafetyCertificateOutlined,
} from "@ant-design/icons";
import type { WorkspaceModule } from "@agentstart/sdk/modules";
const load = () => import("./Page");
export default {
    id: metadata.agentstart.id,
    applicationGroup: { label: "MES 生产执行" },
    homeContent,
    agentSkills,
    dependsOn: metadata.agentstart.dependsOn,
    pages: [
        {
            id: "mes",
            path: "/mes",
            label: "MES 生产驾驶舱",
            description: "车间执行、工单进度与异常跟进",
            home: { order: 90 },
            icon: <DashboardOutlined />,
            menu: false,
            application: { cover,
                category: "制造运营",
                summary: "查看车间工单与生产进度，打开工艺卡并模拟报工。",
                tags: ["MES", "车间", "工单"],
            },
            load,
        },
        {
            id: "mes-orders",
            path: "/mes/orders",
            label: "工单执行与报工",
            description: "开工、报工与本地执行记录",
            home: { order: 90 },
            icon: <FileDoneOutlined />,
            menu: false,
            application: { cover,
                category: "制造运营",
                summary: "模拟工单开工、数量报工与完工校验，追踪执行记录。",
                tags: ["报工", "工单", "生产"],
            },
            load,
        },
        {
            id: "mes-quality",
            path: "/mes/quality",
            label: "首件质量检验",
            description: "尺寸测量、判定与检验记录",
            home: { order: 90 },
            icon: <SafetyCertificateOutlined />,
            menu: false,
            application: { cover,
                category: "制造运营",
                summary: "输入首件测量值，根据尺寸公差计算合格与超差结果。",
                tags: ["质量", "首件", "公差"],
            },
            load,
        },
    ],
} satisfies WorkspaceModule;
