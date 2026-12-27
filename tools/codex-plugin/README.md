# AgentStart 交付插件

此目录包含便携式 [Plugin 清单](plugin.json) 和 [deliver-task 技能](skills/deliver-task/SKILL.md)。技能负责约定输入、输出及自检。自动领取、权限校验、归档和完成请求由 [Worker](../codex-worker/README.md) 处理。

后台执行时无需用户安装桌面插件。Worker 按相对路径读这份技能，与每个任务的 JSON 一同送入 Codex。可通过内网发布包将两份目录一起下发，部署账号须防止任务修改包内容。

如需在桌面复用交付规则，可按[官方本地插件安装流程](https://developers.openai.com/plugins/build/plugins#install-a-local-plugin-manually)将此目录作为 `agentstart-delivery` 引入团队 marketplace，安装后在新会话显式选择 `deliver-task`，提供 instruction、inputs、outputMode、requiredFiles。手工会话只生成工作区成果，不会自动领单或上传。此插件不含 MCP 凭证、可执行 hook 或网络工具。
