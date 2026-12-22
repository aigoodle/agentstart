import workflowUtils from './workflow_utils';

export interface ArrayVariableOption {
  value: string;
  label: string;
  selector: string[];
  schema: any;
}

/** Descend through objects only: fields inside an array belong to each item, not the parent pool. */
export function arrayVariableOptions(nodes: any[]): ArrayVariableOption[] {
  const options: ArrayVariableOption[] = [];
  const visit = (fields: any[], path: string[], label: string) => {
    for (const field of fields) {
      const selector = [...path, field.name];
      const fieldLabel = `${label} / ${field.name}`;
      if (field.type === 'array') options.push({ value: JSON.stringify(selector), label: fieldLabel, selector, schema: field });
      else if (field.type === 'object') visit(field.children ?? [], selector, fieldLabel);
    }
  };
  for (const node of nodes) visit(workflowUtils.getOutputList(node.data, node.type), [node.id], node.data?.label || node.id);
  return options;
}

export function iterationItem(schema?: any) {
  return { name: 'item', type: schema?.itemsType || 'object', label: '当前项',
    description: '当前迭代项', children: schema?.children ?? [] };
}

/** Resolve an END reference so the next iteration can discover fields of an object result. */
export function iterationOutputSchema(graph: any, fieldName: string) {
  const ends = (graph?.nodes ?? []).filter((node: any) => node.type === 'END');
  const fields = ends.flatMap((node: any) => node.data?.output ?? []);
  if (!fieldName) return { type: 'object', children: fields };
  const field = fields.find((candidate: any) => candidate.name === fieldName);
  const selector = field?.variableSelector;
  if (!Array.isArray(selector) || selector.length < 2) return field;
  const source = graph.nodes.find((node: any) => node.id === selector[0]);
  if (!source) return field;
  let candidates = source.type === 'START' ? source.data?.variables ?? [] : workflowUtils.getOutputList(source.data);
  let resolved: any;
  for (const segment of selector.slice(1)) {
    resolved = candidates.find((candidate: any) => candidate.name === segment);
    candidates = resolved?.children ?? [];
  }
  return resolved || field;
}

