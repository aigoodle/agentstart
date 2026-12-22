export type Mode = 'supervised' | 'autonomous';
export interface Member { name: string; role: string; human?: boolean; color: string }
export interface ChatMessage { id: string; actor: string; text: string; at: string; kind?: 'system' | 'handoff' }
export interface Group {
  id: string; name: string; goal: string; mode: Mode; members: Member[];
  messages: ChatMessage[]; step: number; accepted: boolean; assistantTaskId?: string; unread: number;
}
export const members: Member[] = [
  { name: '组织协调员', role: '拆解目标、组建工作群、安排交接', color: '#5975cb' },
  { name: '分析智能体', role: '收集资料、分析问题、整理方案', color: '#347e94' },
  { name: '执行智能体', role: '接收方案、执行任务、提交结果', color: '#578568' },
  { name: '质检智能体', role: '复核成果、验收归档', color: '#8e70ae' },
  { name: '我', role: '监督与决策', human: true, color: '#bd853f' },
];
export const steps = ['分析需求与资料', '执行解决方案', '复核与交付'];
export function uid() { return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 8)}`; }
export function chat(actor: string, text: string, kind?: ChatMessage['kind']): ChatMessage { return { id: uid(), actor, text, kind, at: new Date().toISOString() }; }
export function createGroup(name: string, goal: string, mode: Mode): Group {
  return { id: uid(), name, goal, mode, members: [...members], step: 0, accepted: false, unread: 0, messages: [
    chat('组织协调员', `已根据目标「${goal}」创建工作群。分析、执行、质检三位智能体已加入，${mode === 'supervised' ? '关键方案将交由你确认' : '将按分工自动接力'}。`, 'system'),
    chat('组织协调员', '@分析智能体 请先分析需求与资料，完成后在群内交给执行智能体。', 'handoff'),
  ] };
}
export function seedGroups(): Group[] {
  const first = createGroup('华东交付保障群', '为华东项目制定紧急补货方案，保障本周交付', 'supervised');
  first.id = 'east-delivery'; first.step = 1;
  first.messages = [
    chat('组织协调员', '已根据交付目标创建工作群，并邀请分析、执行和质检智能体加入。', 'system'),
    chat('我', '请优先保障华东项目本周交付。补货方案准备好后，交给我确认。'),
    chat('分析智能体', '已完成库存与交期分析。M-204 伺服驱动器缺口 120 件，建议向苏州恒川自动化补货，预计 3 个工作日交付。'),
    chat('分析智能体', '@执行智能体 分析已完成，请接收补货方案，核对采购明细。需要人工确认后再继续。', 'handoff'),
  ];
  const second = createGroup('设备异常排查群', '分析 DX-800 通信异常并输出排查方案', 'supervised'); second.id = 'device-support'; second.unread = 2;
  const third = createGroup('行业周报协作群', '整理行业动态、编写周报并完成质量复核', 'autonomous'); third.id = 'weekly-report';
  return [first, second, third];
}
export function acceptHandoff(group: Group): Group {
  if (group.accepted || group.step >= steps.length || group.assistantTaskId) return group;
  return { ...group, accepted: true, messages: [...group.messages, chat(members[group.step + 1].name, `已收到交接，开始${steps[group.step]}。资料和上下文已同步。`)] };
}
export function finishStep(group: Group, approved = false): Group {
  if (!group.accepted || group.step >= steps.length) return group;
  if (!approved && (group.assistantTaskId || group.mode === 'supervised' && group.step === 1)) return group;
  const next = group.step + 1;
  return { ...group, step: next, accepted: false, assistantTaskId: undefined, messages: [...group.messages,
    chat(members[group.step + 1].name, `${steps[group.step]}已完成。${next < steps.length ? `@${members[next + 1].name} 请接手${steps[next]}，交接资料已附在协作记录中。` : '成果已复核，任务已交付归档。'}`, next < steps.length ? 'handoff' : 'system') ] };
}
