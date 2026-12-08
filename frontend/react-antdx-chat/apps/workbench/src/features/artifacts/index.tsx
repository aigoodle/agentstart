import { featureMetadata } from '../metadata';
const metadata = featureMetadata('artifacts');
import { homeContent } from "./home";
import { FileDoneOutlined } from "@ant-design/icons";
import type { WorkspaceModule } from "@agentstart/sdk/modules";

export default {
    id: metadata.id,
    homeContent,
    dependsOn: metadata.dependsOn,
    pages: [{
        id: "artifacts",
        path: "/artifacts",
        label: "成果库",
        description: "收好每一份成果",
        home: { order: 60 },
        icon: <FileDoneOutlined />,
        badge: "artifacts",
        load: () => import("./Page"),
    }],
} satisfies WorkspaceModule;
