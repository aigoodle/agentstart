import { homeContent } from "./home";
import { FolderOpenOutlined } from "@ant-design/icons";
import type { WorkspaceModule } from "../../platform/modules";

export default {
    id: "projects",
    homeContent,
    dependsOn: ["tasks"],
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
