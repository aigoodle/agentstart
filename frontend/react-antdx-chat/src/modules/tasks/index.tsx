import { homeContent } from "./home";
import { HistoryOutlined } from "@ant-design/icons";
import type { WorkspaceModule } from "../../platform/modules";

export default {
    id: "tasks",
    homeContent,
    dependsOn: ["chat"],
    pages: [{
        id: "tasks",
        path: "/tasks",
        label: "任务中心",
        description: "追踪每一次探索",
        home: { order: 30 },
        icon: <HistoryOutlined />,
        badge: "tasks",
        load: () => import("./Page"),
    }],
} satisfies WorkspaceModule;
