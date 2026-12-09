# artifacts

工作台内置功能，由 apps/workbench 管理，不再作为独立业务包发布。业务包通过 SDK 接口与此功能交互，不导入这里的实现。

云端成果使用 `@agentstart/client/artifacts`，按会话、文件类型展开，支持状态刷新和临时链接预览/下载。原浏览器收藏继续保留。

后端方案、接入协议、开发计划与验收见 [agentstart-artifact](../../../../../../../agentstart-context/agentstart-artifact/README.md)。
