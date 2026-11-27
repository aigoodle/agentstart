import { ShopOutlined } from "@ant-design/icons";
import type { WorkspaceModule } from "../../platform/modules";

/** One module, one workbench entry, multiple internal business sections. */
export default {
    id: "erp",
    pages: [
        {
            id: "erp",
            path: "/erp",
            label: "ERP 智能体",
            description: "进销存协同与经营分析",
            icon: <ShopOutlined />,
            application: { category: "企业经营", summary: "串联库存、供应商和销售订单，预览经营分析与跟进草稿。", tags: ["进销存", "ERP", "经营分析"] },
            load: () => import("./Page"),
        },
    ],
} satisfies WorkspaceModule;
