import { AppstoreOutlined } from "@ant-design/icons";
import type { WorkspaceModule } from "../../platform/modules";

export default {
    id: "home",
    pages: [{
        id: "home",
        path: "/home",
        label: "工作台",
        description: "发现应用与创作灵感",
        icon: <AppstoreOutlined />,
        load: () => import("./Page"),
    }],
} satisfies WorkspaceModule;
