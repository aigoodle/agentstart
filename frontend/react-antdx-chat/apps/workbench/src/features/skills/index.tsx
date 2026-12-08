import { featureMetadata } from '../metadata';
const metadata = featureMetadata('skills');
import { homeContent } from "./home";
import { ThunderboltOutlined } from "@ant-design/icons";
import type { WorkspaceModule } from "@agentstart/sdk/modules";

import { workspaceTemplates } from "./templates";

export default {
    id: metadata.id,
    homeContent,
    templates: workspaceTemplates,
    dependsOn: metadata.dependsOn,
    pages: [{
        id: "skills",
        path: "/skills",
        label: "能力库",
        description: "给智能体更多灵感",
        home: { order: 50 },
        icon: <ThunderboltOutlined />,
        load: () => import("./Page"),
    }],
} satisfies WorkspaceModule;

export { workspaceTemplates } from "./templates";
