import type { McpServerCatalogItem, ToolCatalogItem } from '../../client';

export interface AgentRagConfiguration {
  promptSupplement: string;
  maxQueries: number;
  maxRounds: number;
  topK: number;
}
export interface AgentCapabilitiesConfiguration {
  tools: ToolCatalogItem[];
  skillIds: string[];
  skillIdsVariable?: string;
  datasetIdsVariable?: string;
  datasetIds: string[];
  ragConfig: AgentRagConfiguration;
  agentParameters: { mcpServers: McpServerCatalogItem[] };
}
export function parseConfiguration(json?: string): Record<string, any> {
  if (!json) return {};
  try {
    const value = JSON.parse(json);
    return value && typeof value === 'object' && !Array.isArray(value) ? value : {};
  } catch { return {}; }
}
export function defaultRagConfiguration(): AgentRagConfiguration {
  return { promptSupplement: '', maxQueries: 6, maxRounds: 3, topK: 6 };
}
export function normalizeAgentStrategy(value?: string): string {
  return (value || 'REACT').replace(/^AGENT_/, '').replace(/^MCP_FUNCTION_CALLING$/, 'FUNCTION_CALLING');
}
export function hydrateAgentCapabilities(app: {
  toolNamesJson?: string; agentModeJson?: string; retrievalConfigJson?: string;
}): AgentCapabilitiesConfiguration {
  const mode = parseConfiguration(app.agentModeJson);
  let names: string[] = [];
  try { const value = JSON.parse(app.toolNamesJson || '[]'); if (Array.isArray(value)) names = value; } catch { /* legacy empty value */ }
  return {
    tools: Array.isArray(mode.tools) ? mode.tools : names.map(name => ({ name, enabled: true })),
    skillIds: [], datasetIds: [],
    ragConfig: { ...defaultRagConfiguration(), ...parseConfiguration(app.retrievalConfigJson).agentRag },
    agentParameters: { mcpServers: Array.isArray(mode.mcpServers) ? mode.mcpServers : [] },
  };
}
export function serializeAgentCapabilities(form: AgentCapabilitiesConfiguration, retrievalConfigJson?: string, agentModeJson?: string) {
  return {
    toolNames: form.tools.filter(tool => tool.enabled !== false).map(tool => tool.name),
    agentMode: { ...parseConfiguration(agentModeJson), tools: form.tools, mcpServers: form.agentParameters.mcpServers },
    retrievalConfigJson: JSON.stringify({ ...parseConfiguration(retrievalConfigJson), agentRag: form.ragConfig }),
  };
}
