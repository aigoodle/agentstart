import { featureMetadata } from '../metadata';
const metadata = featureMetadata('home');
import { AppstoreOutlined } from "@ant-design/icons";
import type { WorkspaceModule } from "@agentstart/sdk/modules";

export default {
    id: metadata.id,
    pages: [{
        id: "home",
        path: "/home",
        label: "工作台",
        description: "发现应用与创作灵感",
        icon: <AppstoreOutlined />,
        load: () => import("./Page"),
    }],
} satisfies WorkspaceModule;
