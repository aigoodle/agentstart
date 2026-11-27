import { HistoryOutlined } from "@ant-design/icons";
import type { WorkspaceModule } from "../../platform/modules";

export default {
    id: "tasks",
    dependsOn: ["chat"],
    pages: [{
        id: "tasks",
        path: "/tasks",
        label: "任务中心",
        description: "追踪每一次探索",
        icon: <HistoryOutlined />,
        badge: "tasks",
        load: () => import("./Page"),
    }],
} satisfies WorkspaceModule;
