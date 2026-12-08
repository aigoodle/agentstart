import { featureMetadata } from '../metadata';
const metadata = featureMetadata('tasks');
import { homeContent } from "./home";
import { HistoryOutlined } from "@ant-design/icons";
import type { WorkspaceModule } from "@agentstart/sdk/modules";

export default {
    id: metadata.id,
    homeContent,
    dependsOn: metadata.dependsOn,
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
