import { createHash } from 'node:crypto';
import * as z from 'zod/v4';
import { AgentStartError } from './client.mjs';
import { contract } from './contract.mjs';

const id = z.string().trim().min(1).max(256).refine(v => v !== '.' && v !== '..', 'Invalid identifier');
const object = z.record(z.string(), z.unknown());
const graph = z.object({ nodes: z.array(object).min(1), edges: z.array(object) }).passthrough();
const schema = shape => z.strictObject(shape);
const segment = value => encodeURIComponent(value);
const pick = (row, fields) => Object.fromEntries(fields.filter(k => row[k] !== undefined).map(k => [k, row[k]]));
const appFields = ['id', 'name', 'description', 'mode', 'published', 'workflowId'];
const canonical = value => Array.isArray(value) ? value.map(canonical)
  : value && typeof value === 'object' ? Object.fromEntries(Object.keys(value).sort().map(k => [k, canonical(value[k])])) : value;
export const graphHash = value => createHash('sha256').update(JSON.stringify(canonical(value ?? null))).digest('hex');
const read = { readOnlyHint: true, destructiveHint: false, idempotentHint: true, openWorldHint: false };
const write = { readOnlyHint: false, destructiveHint: false, idempotentHint: false, openWorldHint: true };

export function createTools(client) {
  const request = (path, method, body) => client.request(path, { method, body });
  const drafts = appId => request(`/apps/${segment(appId)}/workflows`);
  const getDraft = async appId => {
    // GET /workflow/draft can create state; use the non-mutating versions list instead.
    const rows = await drafts(appId);
    const draft = rows.find(row => row.version === 'draft');
    return { draft: draft ?? null, graphHash: graphHash(draft?.graph) };
  };
  const validate = value => request('/workflows/validate', 'POST', { graph: value });
  const definitions = [
    ['workflow_contract', '读取工作流 JSON 格式、变量规则、节点配置提示和最小示例。先调用它，再发现实际节点与资源。', schema({}), read,
      async () => contract],
    ['workflow_catalog', '发现后端当前支持的节点类型和完整流程示例。不会执行节点。', schema({}), read,
      async () => { const [nodeTypes, examples] = await Promise.all([request('/node-types'), request('/workflow-examples')]); return { nodeTypes, examples }; }],
    ['workflow_apps', '列出当前用户可访问的应用，定位要编排的应用 ID。', schema({}), read,
      async () => (await request('/apps')).map(row => pick(row, appFields))],
    ['workflow_create_app', '创建未发布的 workflow/chatflow 应用，供后续保存流程草稿。', schema({ name: z.string().trim().min(1).max(200), description: z.string().optional(), mode: z.enum(['workflow', 'chatflow']).default('workflow') }), write,
      async args => pick(await request('/apps', 'POST', { ...args, published: false }), appFields)],
    ['workflow_resources', '发现已配置模型、连接器动作及输入输出 schema、知识库、应用工具、当前租户成员或部门。模型结果不含凭证配置。',
      schema({ kind: z.enum(['models', 'connectors', 'knowledge', 'tools', 'members', 'departments']),
        appId: id.optional(), keyword: z.string().trim().max(100).optional(), page: z.number().int().positive().optional(), parentId: id.optional() }), read,
      async ({ kind, appId, keyword, page, parentId }) => {
        if (kind === 'members') {
          const response = await request('/organization/members?keyword=' + segment(keyword ?? '') + '&page=' + (page ?? 1) + '&size=30');
          return { ...pick(response, ['page', 'size', 'total']),
            items: response.items.map(row => pick(row, ['id', 'displayName', 'departmentIds', 'primaryDepartmentId', 'roleIds', 'status'])) };
        }
        if (kind === 'departments') {
          const rows = await request('/organization/departments' + (parentId ? '?parentId=' + segment(parentId) : ''));
          return rows.map(row => pick(row, ['id', 'name', 'parentId', 'leaderUserId']));
        }
        if (kind === 'models') return (await request('/models')).map(row => pick(row, ['id', 'providerName', 'modelName', 'modelType', 'enabled', 'isDefault']));
        if (kind === 'connectors') return request('/connectors');
        if (kind === 'knowledge') return request('/datasets');
        if (!appId) throw new AgentStartError('app_id_required', 'kind=tools requires appId');
        return request(`/apps/${segment(appId)}/tools`);
      }],
    ['workflow_get_draft', '只读获取应用草稿和 graphHash。修改已有草稿时保留节点、边和画布元数据。', schema({ appId: id }), read,
      async ({ appId }) => getDraft(appId)],
    ['workflow_versions', '读取应用的草稿和已发布版本。', schema({ appId: id }), read,
      async ({ appId }) => drafts(appId)],
    ['workflow_validate', '编译校验流程：结构、分支、变量引用及引擎配置约束。无保存、无模型调用、无业务副作用。', schema({ graph }), read,
      async args => validate(args.graph)],
    ['workflow_save_draft', '先编译校验，再保存应用草稿。expectedGraphHash 使用 workflow_get_draft 返回值；草稿变化时拒绝覆盖。此检查不是原子锁。',
      schema({ appId: id, graph, expectedGraphHash: z.string().regex(/^[a-f0-9]{64}$/) }), { ...write, destructiveHint: true },
      async ({ appId, graph: value, expectedGraphHash }) => {
        await validate(value);
        const current = await getDraft(appId);
        if (current.graphHash !== expectedGraphHash) throw new AgentStartError('draft_conflict', 'Draft changed. Read it again and merge your changes.');
        const draft = await request(`/apps/${segment(appId)}/workflow/draft`, 'PUT', { graph: value });
        return { draft, graphHash: graphHash(draft.graph) };
      }],
    ['workflow_run', '真实执行临时流程用于调试。会调用模型、HTTP、连接器或发送业务消息，可能计费。执行前先校验和检查副作用；失败/超时后先查询运行记录，禁止盲目重试。',
      schema({ appId: id, graph, data: object.default({}), conversationId: id.optional() }), write,
      async args => { await validate(args.graph); return request('/workflows/run-graph', 'POST', args); }],
    ['workflow_runs', '查询流程运行记录与诊断信息，包含 runId、状态和步骤。workflowId 使用保存/版本结果里的 id。',
      schema({ workflowId: id, limit: z.number().int().min(1).max(100).default(20) }), read,
      async ({ workflowId, limit }) => request(`/workflows/${segment(workflowId)}/runs?limit=${limit}`)],
    ['workflow_publish', '发布草稿为应用正式版本，并可能同步定时触发器。仅在用户明确要求发布时调用。expectedGraphHash 确保发布前检查目标草稿。',
      schema({ appId: id, expectedGraphHash: z.string().regex(/^[a-f0-9]{64}$/), markedName: z.string().optional(), markedComment: z.string().optional() }), { ...write, destructiveHint: true },
      async ({ appId, expectedGraphHash, ...body }) => {
        const current = await getDraft(appId);
        if (!current.draft || current.graphHash !== expectedGraphHash) throw new AgentStartError('draft_conflict', 'Read the draft again before publishing.');
        await validate(current.draft.graph);
        return request(`/apps/${segment(appId)}/workflow/publish`, 'POST', body);
      }],
    ['workflow_run_control', '取消或暂停正在运行的流程，或恢复已暂停流程。恢复可能继续执行业务操作。',
      schema({ runId: id, action: z.enum(['cancel', 'pause', 'resume']), reason: z.string().optional() }), write,
      async ({ runId, action, reason }) => request(`/workflow-runs/${segment(runId)}/${action}`, 'POST', reason ? { reason } : {})],
    ['workflow_signal', '向等待中的流程提交人工输入/审批或事件。使用返回的 resumeToken 和稳定的 eventId 保证回调幂等；会继续执行业务步骤。',
      schema({ runId: id, resumeToken: id, eventId: id, payload: object.default({}) }), { ...write, idempotentHint: true },
      async ({ runId, ...body }) => request(`/workflow-runs/${segment(runId)}/signal`, 'POST', body)],
  ];
  return new Map(definitions.map(([name, description, inputSchema, annotations, execute]) => [name, { name, description, inputSchema, annotations, execute }]));
}

export async function invokeTool(tools, name, args) {
  const tool = tools.get(name);
  if (!tool) throw new AgentStartError('unknown_tool', `Unknown tool: ${name}`);
  const result = tool.inputSchema.safeParse(args);
  if (!result.success) throw new AgentStartError('invalid_arguments', JSON.stringify(result.error.issues.map(({ path, message }) => ({ path, message }))));
  return tool.execute(result.data);
}
