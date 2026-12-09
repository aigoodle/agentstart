import type { ConnectorDefinition, ConnectorInstallation } from '../../../connector-hub/types';
import { parseJsonSchema } from '../../../connector-hub/types';
import { schemaOutputFields } from '../../../connector-hub/schema-ui';

/** Plugin nodes use the CONNECTOR engine type; their configuration is declarative. */
export function pluginWorkflowNodes(definitions: ConnectorDefinition[], _legacyInstallations?: ConnectorInstallation[]) {
  return definitions.filter(definition => definition.key.provider === 'plugin').flatMap(definition => {
    return definition.actions.flatMap(action => {
      const registration = action.metadata?.workflowNode;
      if (!registration || typeof registration !== 'object' || Array.isArray(registration)) return [];
      const config = registration as Record<string, unknown>;
      const schema = parseJsonSchema(action.inputSchema);
      const inputs = Object.fromEntries(Object.entries(schema.properties ?? {})
        .filter(([, field]) => field.default !== undefined).map(([key, field]) => [key, field.default]));
      const label = typeof config.title === 'string' ? config.title : action.name;
      const icon = typeof config.icon === 'string' && /^[a-z][a-z0-9-]{0,40}$/.test(config.icon) ? config.icon : 'connector';
      const outputSchema = parseJsonSchema(action.outputSchema);
      return [{
        key: `${definition.key.provider}:${definition.key.connectorId}:${action.id}`,
        type: 'CONNECTOR', label, icon,
        description: typeof config.description === 'string' ? config.description : action.description ?? definition.description ?? '',
        async: action.metadata?.executionMode === 'ASYNC',
        data: {
          label, description: definition.description ?? '', workflowPlugin: true, workflowIcon: icon,
          connectorMode: 'CONNECTOR_ACTION', provider: definition.key.provider,
          connectorId: definition.key.connectorId, connectorName: definition.name,
          actionId: action.id, actionName: action.name, installationId: null,
          connectionSource: 'DEFAULT', inputs, outputKey: 'result',
          ...(typeof config.taskTimeoutSeconds === 'number' && Number.isFinite(config.taskTimeoutSeconds)
            ? { taskTimeoutSeconds: Math.min(86400, Math.max(1, Math.floor(config.taskTimeoutSeconds))) } : {}),
          ...(action.timeout && /^PT[0-9]+S$/.test(action.timeout)
            ? { timeoutMillis: Math.min(3600000, Math.max(1000, Number(action.timeout.slice(2, -1)) * 1000)) } : {}),
          output: [{ type: 'object', name: 'result', label: '执行结果', value: {}, children: [
            { type: 'boolean', name: 'success', label: '是否成功', value: true },
            { type: outputSchema.type ?? 'object', name: 'data', label: '业务数据', value: outputSchema.type === 'array' ? [] : {}, children: schemaOutputFields(outputSchema) },
          ] }, ...schemaOutputFields(outputSchema).filter(field => ['files', 'images', 'imageUrl', 'video', 'videoUrl'].includes(field.name))],
        },
      }];
    });
  });
}
