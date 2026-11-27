import { ThunderboltOutlined } from "@ant-design/icons";
import type { WorkspaceModule } from "../../platform/modules";

export default {
    id: "skills",
    dependsOn: ["chat"],
    pages: [{
        id: "skills",
        path: "/skills",
        label: "能力库",
        description: "给智能体更多灵感",
        icon: <ThunderboltOutlined />,
        load: () => import("./Page"),
    }],
} satisfies WorkspaceModule;

export { workspaceTemplates } from "./templates";
