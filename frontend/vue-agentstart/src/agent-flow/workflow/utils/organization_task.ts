import { schemaFields } from './agent';

export const assignmentLabels: Record<string, string> = {
  USER: '指定成员', DEPARTMENT_LEADER: '部门主管', ROLE: '按角色', SMART: '智能推荐',
};
export const executionLabels: Record<string, string> = {
  HUMAN_ONLY: '仅本人办理', DRAFT_CONFIRM: '智能体拟稿，本人确认', AUTO_LIMITED: '授权范围内自动完成',
};
export const organizationDefaults = {
  title: '整理工作摘要',
  taskType: 'work.summary',
  inputs: { description: '{{#sys.description#}}{{#sys.query#}}' },
  assignment: { mode: 'USER', userId: '' },
  execution: { mode: 'HUMAN_ONLY' },
  delivery: { conversationId: '', groupCard: 'SUMMARY_ONLY', audience: 'ASSIGNEE' },
  resultSchema: { type: 'object', required: ['text'], properties: { text: { type: 'string', minLength: 1, title: '工作摘要' } } },
  remindAfterSeconds: 0, escalateAfterSeconds: 0, onEscalation: 'DEPARTMENT_LEADER', timeoutSeconds: 86400,
};

export function organizationOutputs(data: any) {
  return [
    ...Object.entries({ workItemId: '任务 ID', outcome: '交付状态', assigneeUserId: '责任人 ID',
      executedBy: '执行者', reviewedBy: '复核人', reason: '拒绝原因' })
      .map(([name, label]) => ({ name, label, type: 'string' })),
    { name: 'result', label: '交付内容', type: 'object', children: schemaFields(data.resultSchema) },
    { name: 'artifactRefs', label: '成果引用', type: 'array' },
  ];
}

function inlineSchema(value: unknown): boolean {
  if (!value || typeof value !== 'object') return true;
  return Object.entries(value).every(([key, child]) =>
    !['$ref', '$dynamicRef', '$recursiveRef', '$schema', '$id'].includes(key) && inlineSchema(child));
}

export function organizationIssue(data: any): string {
  const assignment = data.assignment;
  const text = (value: unknown) => typeof value === 'string' && value.trim().length > 0;
  if (!text(data.title) || !text(data.taskType)) return '请填写任务标题和任务类型';
  if (data.title.length > 200 || data.taskType.length > 96 || data.taskType.includes('{{#')) return '任务标题过长或任务类型无效';
  if (!Object.hasOwn(assignmentLabels, assignment?.mode)) return '请选择指派方式';
  if (assignment.mode === 'USER' && !text(assignment.userId)) return '请选择责任人';
  if (assignment.mode === 'ROLE' && !text(assignment.roleId)) return '请选择角色';
  if ([assignment.departmentId, assignment.roleId].some(id => id != null
    && (typeof id !== 'string' || id.length > 128 || id.includes('{{#')))) return '部门和角色需使用静态标识';
  if (!Object.hasOwn(executionLabels, data.execution?.mode)) return '请选择执行方式';
  if (data.inputs != null && (typeof data.inputs !== 'object' || Array.isArray(data.inputs))) return '输入须为 JSON 对象';
  if (data.resultSchema?.type !== 'object') return '交付内容须有对象类型的 JSON Schema';
  if (!inlineSchema(data.resultSchema)) return '交付要求仅支持内联 JSON Schema';
  const { timeoutSeconds: limit, remindAfterSeconds: reminder = 0, escalateAfterSeconds: escalation = 0 } = data;
  if (![limit, reminder, escalation].every(Number.isSafeInteger) || limit <= 0 || limit > 315360000 || reminder < 0 || escalation < 0
    || reminder >= limit || escalation >= limit || (escalation > 0 && escalation <= reminder)) return '请按顺序设置提醒、升级与截止时间';
  if (escalation && data.onEscalation !== 'DEPARTMENT_LEADER') return '升级对象应为部门主管';
  return '';
}
