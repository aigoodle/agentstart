import metadata from '../package.json';
import cover from "./assets/cover.svg";
import agentSkills from "./agent-skills.json";
import { homeContent } from "./home";
import { ShopOutlined } from "@ant-design/icons";
import type { WorkspaceModule } from "@agentstart/sdk/modules";

/** One module, one workbench entry, multiple internal business sections. */
export default {
    id: metadata.agentstart.id,
    applicationGroup: { label: "ERP 经营工作台", functions: [
        { id: 'overview', pageId: 'erp', label: '经营概览', search: {} },
        { id: 'inventory', pageId: 'erp', label: '库存管理', search: { view: 'inventory' } },
        { id: 'suppliers', pageId: 'erp', label: '供应商管理', search: { view: 'suppliers' } },
        { id: 'sales', pageId: 'erp', label: '销售订单', search: { view: 'sales' } },
        { id: 'purchases', pageId: 'erp', label: '采购订单', search: { view: 'purchases' } },
        { id: 'customers', pageId: 'erp', label: '客户管理', search: { view: 'customers' } },
    ] },
    homeContent,
    agentSkills,
    pages: [
        {
            id: "erp",
            path: "/erp",
            label: "ERP 智能体",
            description: "进销存协同与经营分析",
            home: { order: 70 },
            icon: <ShopOutlined />,
            application: { cover, category: "企业经营", summary: "串联库存、供应商和销售订单，预览经营分析与跟进草稿。", tags: ["进销存", "ERP", "经营分析"] },
            load: () => import("./Page"),
        },
    ],
} satisfies WorkspaceModule;
