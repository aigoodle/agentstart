import { qs, type HttpCore } from './core';
import type {
  ConnectorConnection, ConnectorConnectionTestResult, ConnectorDefinition, ConnectorExecutionRecord,
  ConnectorInstallation, ConnectorResult, SaveConnectorConnection,
} from '../connector-hub/types';

const enc = encodeURIComponent;

/** Callable business connector catalog — channel gateways live in {@link ChannelsNamespace}. */
export interface ConnectorsNamespace {
  uploadAudio(file: File): Promise<{ artifactId: string }>;
  artifactUrl(id: string, download: boolean): Promise<string>;
  list(): Promise<ConnectorDefinition[]>;
  get(provider: string, connectorId: string): Promise<ConnectorDefinition>;
  refresh(): Promise<ConnectorDefinition[]>;
  execute(provider: string, connectorId: string, actionId: string,
    args?: Record<string, unknown>, tenantId?: string, timeoutMs?: number): Promise<ConnectorResult>;
  queryTask(provider: string, connectorId: string, actionId: string,
    query: { executionId: string; arguments: Record<string, unknown>; pluginTask: Record<string, unknown> }): Promise<ConnectorResult>;
  listInstallations(tenantId?: string): Promise<ConnectorInstallation[]>;
  synchronize(tenantId?: string): Promise<ConnectorInstallation[]>;
  setInstallationEnabled(id: string, enabled: boolean, tenantId?: string): Promise<ConnectorInstallation>;
  listConnections(tenantId?: string): Promise<ConnectorConnection[]>;
  getPublicConfiguration(id: string): Promise<Record<string, unknown>>;
  setDefaultConnection(id: string): Promise<void>;
  getModelConfiguration(id: string): Promise<Record<string, unknown>>;
  saveConnection(request: SaveConnectorConnection): Promise<ConnectorConnection>;
  deleteConnection(id: string, tenantId?: string): Promise<void>;
  testConnection(id: string, tenantId?: string): Promise<ConnectorConnectionTestResult>;
  listExecutions(params?: { tenantId?: string; provider?: string; connectorId?: string; status?: string; limit?: number }): Promise<ConnectorExecutionRecord[]>;
}

export function createConnectorsNamespace(core: HttpCore): ConnectorsNamespace {
  return {
    uploadAudio: file => core.request('/audio-files', {
      method: 'POST', headers: { 'Content-Type': 'application/octet-stream' }, body: file,
    }),
    async artifactUrl(id, download) {
      const { url } = await core.request<{ url: string }>(`/artifacts/${enc(id)}/url?download=${download}`);
      if (/^https?:\/\//i.test(url)) return url;
      if (url.startsWith('/') && !url.startsWith('//')) return core.proxyBase + url;
      throw new Error('文件地址无效');
    },
    list: () => core.request('/connectors'),
    get: (provider, id) => core.request(`/connectors/${enc(provider)}/${enc(id)}`),
    refresh: () => core.request('/connectors/refresh', { method: 'POST' }),
    execute: (provider, id, action, args = {}, _tenantId, timeoutMs) => {
      const path = `/connectors/${enc(provider)}/${enc(id)}/actions/${enc(action)}/execute`;
      const init = { method: 'POST', body: JSON.stringify(args) };
      return timeoutMs
        ? core.request<ConnectorResult>(path, init, { timeoutMs })
        : core.request<ConnectorResult>(path, init);
    },
    queryTask: (provider, id, action, query) => core.request(
      `/connectors/${enc(provider)}/${enc(id)}/actions/${enc(action)}/tasks/query`,
      { method: 'POST', body: JSON.stringify(query) },
    ),
    listInstallations: () => core.request('/connector-installations'),
    synchronize: () => core.request('/connector-installations/synchronize', { method: 'POST' }),
    setInstallationEnabled: (id, enabled) => core.request(
      `/connector-installations/${enc(id)}/${enabled ? 'enable' : 'disable'}`,
      { method: 'POST' },
    ),
    listConnections: () => core.request('/connector-connections'),
    getPublicConfiguration: (id) => core.request(`/connector-connections/${enc(id)}/public-configuration`),
    setDefaultConnection: (id) => core.request(`/connector-connections/${enc(id)}/default`, { method: 'POST' }),
    getModelConfiguration: (id) => core.request(`/connector-connections/${enc(id)}/model-configuration`),
    saveConnection: (request) => core.request('/connector-connections', { method: 'POST', body: JSON.stringify(request) }),
    deleteConnection: (id) => core.request(`/connector-connections/${enc(id)}`, { method: 'DELETE' }),
    testConnection: (id) => core.request(`/connector-connections/${enc(id)}/test`, { method: 'POST' }),
    listExecutions: (params = {}) => {
      const { tenantId: _ignored, ...trustedParams } = params;
      return core.request(`/connector-executions${qs(trustedParams)}`);
    },
  };
}
