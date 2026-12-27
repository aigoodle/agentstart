import type { WorkflowPluginNode } from '../../../client/workflows';
import type {
  ConnectorAction,
  ConnectorDefinition,
  ConnectorInstallation,
  JsonSchema,
} from '../../../connector-hub/types';
import { durationSeconds, parseJsonSchema } from '../../../connector-hub/types';
export { durationSeconds } from '../../../connector-hub/types';
import { schemaOutputFields } from '../../../connector-hub/schema-ui';

// 兼容尚未提供独立目录接口的服务端。
export function legacyPluginEntries(definitions: ConnectorDefinition[]): WorkflowPluginNode[] {
  return definitions
    .filter((item) => item.key.provider === 'plugin')
    .flatMap((definition) =>
      definition.actions.flatMap((action) => {
        const registration = action.metadata?.workflowNode;
        if (!registration || typeof registration !== 'object' || Array.isArray(registration))
          return [];
        const config = registration as Record<string, unknown>;
        return [
          {
            pluginId: definition.key.connectorId,
            pluginName: definition.name,
            version: definition.version,
            id: action.id,
            actions: [action],
            defaults: {},
            title: typeof config.title === 'string' ? config.title : action.name,
            icon:
              typeof config.icon === 'string' && /^[a-z][a-z0-9-]{0,40}$/.test(config.icon)
                ? config.icon
                : 'connector',
            description:
              typeof config.description === 'string'
                ? config.description
                : (action.description ?? definition.description),
          },
        ];
      }),
    );
}

export function defaultsOf(schema: JsonSchema) {
  const defaults = Object.entries(schema.properties ?? {})
    .filter(([, field]) => field.default !== undefined)
    .map(([key, field]) => [key, field.default]);
  // 数组和对象不能在同一插件的不同画布节点间共享。
  return JSON.parse(JSON.stringify(Object.fromEntries(defaults))) as Record<string, unknown>;
}

export function actionsForCanvas(entries: WorkflowPluginNode[], nested: boolean) {
  if (!nested) return entries;
  // 混合节点在循环中仍可选用同步功能。
  return entries
    .map((entry) => ({
      ...entry,
      actions: entry.actions.filter((action) => action.metadata?.executionMode !== 'ASYNC'),
    }))
    .filter((entry) => entry.actions.length);
}

export function pluginActionData(entry: WorkflowPluginNode, action: ConnectorAction) {
  const outputSchema = parseJsonSchema(action.outputSchema);
  const fields = schemaOutputFields(outputSchema);
  const legacy = action.metadata?.workflowNode as Record<string, unknown> | undefined;
  const taskTimeout = action.metadata?.taskTimeoutSeconds ?? legacy?.taskTimeoutSeconds;
  const seconds = durationSeconds(action.timeout);
  return {
    actionId: action.id,
    actionName: action.name,
    workflowAsync: action.metadata?.executionMode === 'ASYNC',
    inputs: { ...defaultsOf(parseJsonSchema(action.inputSchema)), ...entry.defaults },
    ...(typeof taskTimeout === 'number' && Number.isFinite(taskTimeout)
      ? { taskTimeoutSeconds: Math.min(86400, Math.max(1, Math.floor(taskTimeout))) }
      : {}),
    ...(seconds ? { timeoutMillis: Math.min(3600000, Math.max(1000, seconds * 1000)) } : {}),
    output: [
      {
        type: 'object',
        name: 'result',
        label: '执行结果',
        value: {},
        children: [
          { type: 'boolean', name: 'success', label: '是否成功', value: true },
          {
            type: outputSchema.type ?? 'object',
            name: 'data',
            label: '业务数据',
            value: outputSchema.type === 'array' ? [] : {},
            children: fields,
          },
        ],
      },
      ...fields.filter((field) =>
        ['files', 'images', 'imageUrl', 'video', 'videoUrl'].includes(field.name),
      ),
    ],
  };
}

export function pluginNode(entry: WorkflowPluginNode) {
  const data = pluginActionData(entry, entry.actions[0]);
  return {
    key: ['plugin', entry.pluginId, entry.id].join(':'),
    type: 'CONNECTOR',
    label: entry.title,
    icon: entry.icon,
    description: entry.description ?? '',
    async: data.workflowAsync,
    keywords: [
      entry.pluginName,
      entry.pluginId,
      ...entry.actions.flatMap((action) => [action.id, action.name]),
    ].join(' '),
    actionCount: entry.actions.length,
    data: {
      label: entry.title,
      description: entry.description ?? '',
      workflowPlugin: true,
      workflowIcon: entry.icon,
      workflowNodeId: entry.id,
      connectorMode: 'CONNECTOR_ACTION',
      provider: 'plugin',
      connectorId: entry.pluginId,
      connectorName: entry.pluginName,
      installationId: null,
      connectionSource: 'DEFAULT',
      outputKey: 'result',
      ...data,
    },
  };
}

export function pluginWorkflowNodes(
  definitions: ConnectorDefinition[],
  _legacyInstallations?: ConnectorInstallation[],
) {
  return legacyPluginEntries(definitions).map(pluginNode);
}
