import { featureMetadata } from '../metadata';
const metadata = featureMetadata('projects');
import { homeContent } from "./home";
import { FolderOpenOutlined } from "@ant-design/icons";
import type { WorkspaceModule } from "@agentstart/sdk/modules";

export default {
    id: metadata.id,
    homeContent,
    dependsOn: metadata.dependsOn,
    pages: [{
        id: "projects",
        path: "/projects",
        label: "项目空间",
        description: "让工作井然有序",
        home: { order: 40 },
        icon: <FolderOpenOutlined />,
        badge: "projects",
        load: () => import("./Page"),
    }],
} satisfies WorkspaceModule;
