import { AppstoreOutlined } from "@ant-design/icons";
import type { WorkspaceModule } from "../../platform/modules";
import { chatComposer } from "../chat";

export default {
    id: "home",
    dependsOn: ["chat", "skills"],
    pages: [{
        id: "home",
        path: "/home",
        label: "工作台",
        description: "从想法开始",
        icon: <AppstoreOutlined />,
        load: () => import("./Page"),
        footer: chatComposer,
    }],
} satisfies WorkspaceModule;
