import { homeContent } from "./home";
import { AppstoreAddOutlined } from "@ant-design/icons";
import type { WorkspaceModule } from "../../platform/modules";
export default {
    id: "applications",
    homeContent,
    pages: [
        {
            id: "applications",
            path: "/applications",
            label: "应用中心",
            description: "发现、收藏与切换业务智能体",
            home: { order: 20 },
            icon: <AppstoreAddOutlined />,
            load: () => import("./Page"),
        },
    ],
} satisfies WorkspaceModule;
