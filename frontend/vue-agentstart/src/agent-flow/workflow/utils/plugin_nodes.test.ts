import { describe, expect, it } from 'vitest';
import { pluginWorkflowNodes } from './plugin_nodes';
import type { ConnectorDefinition, ConnectorInstallation } from '../../../connector-hub/types';

export const definition: ConnectorDefinition = {
  key: { provider: 'plugin', connectorId: 'media.image' }, name: '图片生成',
  actions: [{ id: 'generate', name: '生成图片', timeout: 'PT180S',
    inputSchema: JSON.stringify({ type: 'object', properties: {
      mode: { type: 'string', default: 'TEXT_TO_IMAGE' }, model: { type: 'object' },
    } }), outputSchema: JSON.stringify({ type: 'object', properties: {
      imageUrl: { type: 'string' }, images: { type: 'array', items: { type: 'object', properties: { url: { type: 'string' } } } },
    } }), metadata: { workflowNode: { title: '图片生成' } },
  }],
};
export const installation: ConnectorInstallation = {
  id: 'installed-image', tenantId: 'tenant-a', provider: 'plugin', connectorId: 'media.image', enabled: true,
};

describe('plugin workflow registration', () => {
  it('registers code plugin actions independently of tenant records', () => {
    expect(pluginWorkflowNodes([definition])).toHaveLength(1);
    expect(pluginWorkflowNodes([definition], [])).toHaveLength(1);
    expect(pluginWorkflowNodes([definition], [{ ...installation, enabled: false }])).toHaveLength(1);
    expect(pluginWorkflowNodes([{ ...definition, actions: [{ ...definition.actions[0], metadata: {} }] }], [installation])).toEqual([]);
    const [node] = pluginWorkflowNodes([definition], [installation]);
    expect(node).toMatchObject({ type: 'CONNECTOR', label: '图片生成', data: {
      workflowPlugin: true, installationId: null, connectorMode: 'CONNECTOR_ACTION',
      provider: 'plugin', connectorId: 'media.image', actionId: 'generate', timeoutMillis: 180000,
      inputs: { mode: 'TEXT_TO_IMAGE' },
    } });
    expect(node.data.output.find(field => field.name === 'result')?.children?.[1]?.children?.map(field => field.name)).toEqual(['imageUrl', 'images']);
  });
  it('keeps different actions on the same generic node type separately selectable', () => {
    const nodes = pluginWorkflowNodes([{ ...definition, actions: [definition.actions[0], { ...definition.actions[0], id: 'edit' }] }], [installation]);
    expect(nodes.map(node => node.key)).toEqual(['plugin:media.image:generate', 'plugin:media.image:edit']);
  });
});
