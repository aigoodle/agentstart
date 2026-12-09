import { describeDigitalHuman } from './submission';
import type { ConversationRuntime } from '@agentstart/sdk/conversations';
import { Result } from './ConversationResult';
import { ConversationToolbar as Toolbar } from './CreationToolbar';
import { restoreProject, validateProject } from './model';
const placeholder = '输入修改后的完整口播文案，本轮将替换上一版口播…';
const execute: ConversationRuntime['execute'] = async ({ input, snapshot, signal }) => {
    const project = restoreProject(snapshot.project);
    project.script = input.trim();
    const warnings = validateProject(project);
    if (warnings.length) throw new Error(warnings);
    if (signal.aborted) throw new DOMException('已取消', 'AbortError');
    return { text: '已整理本轮数字人创作方案，支持继续更换角色、调整画幅和口播。当前未接入口型驱动视频生成服务。', snapshot: { project, pageId: 'digital-human' }, data: { project, pageId: 'digital-human' } };
};

export default { Result, Toolbar, placeholder, describe: describeDigitalHuman, execute } satisfies ConversationRuntime;
