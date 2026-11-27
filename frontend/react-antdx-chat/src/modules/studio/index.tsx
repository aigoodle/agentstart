import {
    CameraOutlined,
    FileImageOutlined,
    PictureOutlined,
    PlaySquareOutlined,
    ScissorOutlined,
    VideoCameraOutlined,
} from "@ant-design/icons";
import type { WorkspaceModule } from "../../platform/modules";
import { scenarios } from "./model";
const icons = [
    <PictureOutlined />,
    <FileImageOutlined />,
    <CameraOutlined />,
    <VideoCameraOutlined />,
    <PlaySquareOutlined />,
    <ScissorOutlined />,
    <VideoCameraOutlined />,
];
export default {
    id: "studio",
    pages: scenarios.map((item, i) => ({
        id: item.id,
        path: item.path,
        label: item.label,
        description: item.description,
        icon: icons[i],
        menu: false,
        application: {
            category: "内容创作",
            summary: item.description,
            tags:
                item.mode === "image"
                    ? ["文生图", "自媒体", "视觉"]
                    : item.mode === "remix"
                      ? ["视频", "改写", "参考素材"]
                      : ["视频", "分镜", "预览"],
        },
        load: () => import("./Page"),
    })),
} satisfies WorkspaceModule;
