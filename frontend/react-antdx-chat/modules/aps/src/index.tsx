import metadata from '../package.json';
import agentSkills from "./agent-skills.json";
import { homeContent } from "./home";
import {
    BarChartOutlined,
    CalendarOutlined,
    ThunderboltOutlined,
} from "@ant-design/icons";
import type { WorkspaceModule } from "@agentstart/sdk/modules";
const load = () => import("./Page");
export default {
    id: metadata.agentstart.id,
    applicationGroup: { label: "APS 智能排产" },
    homeContent,
    agentSkills,
    pages: [
        {
            id: "aps",
            path: "/aps",
            label: "APS 智能排产",
            description: "工序甘特图与有限产能试算",
            home: { order: 100 },
            icon: <CalendarOutlined />,
            menu: false,
            application: {
                cover: homeContent.items[0]?.image,
                category: "制造运营",
                summary: "在设备时间轴上调整工序，检查冲突并比较排产方案。",
                tags: ["APS", "甘特图", "有限产能"],
            },
            load,
        },
        {
            id: "aps-urgent",
            path: "/aps/urgent",
            label: "急单插单推演",
            description: "比较插单对交付与负荷的影响",
            home: { order: 100 },
            icon: <ThunderboltOutlined />,
            menu: false,
            application: {
                cover: homeContent.items[0]?.image,
                category: "制造运营",
                summary: "加入一笔急单，比较交期优先与短工序优先的排程结果。",
                tags: ["急单", "方案对比", "APS"],
            },
            load,
        },
        {
            id: "aps-capacity",
            path: "/aps/capacity",
            label: "设备产能负荷",
            description: "设备停机与产能瓶颈演示",
            home: { order: 100 },
            icon: <BarChartOutlined />,
            menu: false,
            application: {
                cover: homeContent.items[0]?.image,
                category: "制造运营",
                summary: "模拟加工中心停机，重新分配工序并查看资源负荷。",
                tags: ["设备", "负荷", "停机推演"],
            },
            load,
        },
    ],
} satisfies WorkspaceModule;
