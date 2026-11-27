import { FileDoneOutlined } from "@ant-design/icons";
import type { WorkspaceModule } from "../../platform/modules";

export default {
    id: "artifacts",
    dependsOn: ["tasks"],
    pages: [{
        id: "artifacts",
        path: "/artifacts",
        label: "成果库",
        description: "收好每一份成果",
        icon: <FileDoneOutlined />,
        badge: "artifacts",
        load: () => import("./Page"),
    }],
} satisfies WorkspaceModule;
