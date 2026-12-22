import workflowUtils from './workflow_utils';

type Fields = Record<string, any>;
type DraftNode = Fields & { id: string; type: string; data: Fields };
type DraftEdge = Fields & { id: string; source: string; target: string };
type Graph = Fields & { nodes: DraftNode[]; edges: DraftEdge[] };

const legacyTypes: Record<string, string> = {
  CONDITION: 'IF_ELSE', CLASSIFIER: 'QUESTION_CLASSIFIER', HTTP: 'HTTP_REQUEST',
  TEMPLATE: 'TEMPLATE_TRANSFORM', VARIABLE: 'VARIABLE_AGGREGATOR',
};

function isObject(value: unknown): value is Fields {
  return !!value && typeof value === 'object' && !Array.isArray(value);
}

/** The API permits missing layout and edge ids. Never substitute the new-app seed for a saved draft. */
export function readDraftGraph(json: string): Graph {
  const graph = JSON.parse(json);
  if (!Array.isArray(graph?.nodes) || !graph.nodes.length || !Array.isArray(graph.edges)) {
    throw new Error('草稿缺少节点或连线列表');
  }
  const ids = new Set<string>();
  for (const [index, node] of graph.nodes.entries()) {
    const id = String(node?.id ?? '');
    if (!id.trim() || ids.has(id) || typeof node.type !== 'string' || !node.type.trim()
      || (node.data != null && !isObject(node.data))) throw new Error('草稿节点格式有误或 ID 重复');
    ids.add(id);
    node.id = id;
    const type = node.type.toUpperCase().replace(/-/g, '_');
    node.type = legacyTypes[type] ?? type;
    node.data ??= {};
    if (!Number.isFinite(node.position?.x) || !Number.isFinite(node.position?.y)) {
      node.position = { x: 80 + 400 * index, y: 100 };
    }
  }
  const edgeIds = new Set<string>();
  for (const [index, edge] of graph.edges.entries()) {
    if (!ids.has(String(edge?.source)) || !ids.has(String(edge?.target))) throw new Error('草稿连线缺少对应节点');
    edge.source = String(edge.source);
    edge.target = String(edge.target);
    edge.id = edge.id ? String(edge.id) : 'draft-edge-' + index;
    if (edgeIds.has(edge.id)) throw new Error('草稿连线 ID 重复');
    edgeIds.add(edge.id);
  }
  return graph;
}

function prepareCases(data: Fields) {
  // Backend flat predicates use true/false handles. An injected cases: [] would always take false.
  if (!Array.isArray(data.cases) && Array.isArray(data.conditions)) {
    data.cases = [{ id: 'true', conditions: data.conditions, logicalOperator: data.logicalOperator ?? 'and' }];
  }
  for (const branch of data.cases ?? []) {
    branch.id ??= branch.caseId ?? 'true';
    for (const condition of branch.conditions ?? []) {
      // Show aliases in the existing selector; the original spelling survives an unchanged save.
      condition.operator = workflowUtils.conditionOperator(condition.operator);
      if (!condition.variableSelector?.length && typeof condition.variable === 'string') {
        condition.variableSelector = condition.variable.split('.');
      }
    }
  }
}

/** Keep defaults and compatibility aliases in the editor, without writing them over runtime config. */
function persistedData(original: Fields, initial: Fields, current: Fields): Fields {
  const result = { ...current };
  for (const key of Object.keys(initial)) {
    if (JSON.stringify(current[key]) === JSON.stringify(initial[key])) {
      if (Object.prototype.hasOwnProperty.call(original, key)) result[key] = original[key];
      else delete result[key];
    } else if (isObject(current[key]) && isObject(initial[key]) && isObject(original[key])) {
      result[key] = persistedData(original[key], initial[key], current[key]);
    }
  }
  return result;
}

/** Vue Flow mutates its input. Keep the original JSON separate from form defaults and transient UI state. */
export function createDraftCanvas(graph: Graph, defaultLabel: (type: string) => string) {
  const nodes: DraftNode[] = JSON.parse(JSON.stringify(graph.nodes));
  for (const node of nodes) {
    const data = node.data ??= {};
    data.label ||= node.title || defaultLabel(node.type);
    if (node.type === 'IF_ELSE') prepareCases(data);
    if (node.type === 'CODE') {
      data.code ??= data.config?.code ?? '';
      data.code_language ??= data.language ?? data.config?.language ?? 'jexl';
    }
  }
  workflowUtils.initNodeDefaultData(nodes);
  const originals = new Map(graph.nodes.map((node, i) => [node.id, {
    node, initial: JSON.parse(JSON.stringify(nodes[i].data)),
  }]));
  const routes = new Map(graph.edges.map(edge => [edge.id, edge]));
  return {
    nodes,
    edges: JSON.parse(JSON.stringify(graph.edges)),
    serialize(currentNodes: DraftNode[], currentEdges: DraftEdge[], viewport: Fields) {
      return {
        ...graph,
        nodes: currentNodes.map(node => {
          const source = originals.get(node.id);
          if (!source || source.node.type !== node.type) return node;
          const data = persistedData(source.node.data ?? {}, source.initial, node.data);
          return { ...source.node, position: node.position, data };
        }),
        edges: currentEdges.map(edge => {
          const before = routes.get(edge.id);
          if (before && before.source === edge.source && before.target === edge.target
            && (before.sourceHandle ?? null) === (edge.sourceHandle ?? null)
            && (before.targetHandle ?? null) === (edge.targetHandle ?? null)) return before;
          return edge;
        }),
        viewport: { ...graph.viewport, ...viewport },
      };
    },
  };
}
