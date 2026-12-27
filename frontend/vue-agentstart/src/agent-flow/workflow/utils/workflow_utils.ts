import { agentOutputs } from './agent';
import { organizationOutputs } from './organization_task';
import { useWorkflowStore } from '@/stores/workflow';
import langUtils from '@/utils/langUtils';
import nodeCardForm from '@/workflow/utils/node_card_form';
import { synchronizeStartTriggerOutputs } from '@/workflow/utils/start_trigger_outputs';

const conditionAliases: Record<string, string> = {
  not_empty: 'IS_NOT_EMPTY', empty: 'IS_EMPTY', equals: 'IS', not_equals: 'IS_NOT',
};

export default {
  conditionOperators: [
    { value: 'CONTAINS', label: '包含' },
    { value: 'NOT_CONTAINS', label: '不包含' },
    { value: 'STARTS_WITH', label: '开始是' },
    { value: 'ENDS_WITH', label: '结束是' },
    { value: 'IS', label: '是' },
    { value: 'regex', label: '匹配正则' },
    { value: 'not_regex', label: '不匹配正则' },
    { value: 'IS_NOT', label: '不是' },
    { value: 'IS_EMPTY', label: '为空' },
    { value: 'IS_NOT_EMPTY', label: '不为空' },
    { value: '>', label: '大于' },
    { value: '>=', label: '大于或等于' },
    { value: '<', label: '小于' },
    { value: '<=', label: '小于或等于' },
  ],
  agentStrategy: [
    { value: 'AGENT_REACT', label: 'Agent React' },
    { value: 'AGENT_FUNCTION_CALLING', label: 'Agent Function Calling' },
    { value: 'MCP_FUNCTION_CALLING', label: 'Mcp Function Calling' },
  ],
  conditionOperator(value: string) {
    const key = String(value).toLowerCase();
    return conditionAliases[key] ?? this.conditionOperators.find(it => it.value.toLowerCase() === key)?.value ?? value;
  },
  getOperator(value: string) {
    const key = this.conditionOperator(value);
    return this.conditionOperators.find(it => it.value === key)?.label ?? value;
  },
  initNodeDefaultData: (nodes: any) => {
    function deepMerge(obj1: any, obj2: any) {
      const result = { ...obj1 };

      for (const key in obj2) {
        if (Object.prototype.hasOwnProperty.call(obj2, key)) {
          result[key] =
            typeof obj2[key] === 'object' &&
            obj2[key] !== null &&
            !Array.isArray(obj2[key])
              ? deepMerge(obj1[key] || {}, obj2[key])
              : obj2[key];
        }
      }

      return result;
    }

    if (nodes && nodes.length > 0) {
      for (const node of nodes) {
        const configFormData = nodeCardForm[node.type];
        const nodeData = node.data;
        const configData = langUtils.clone(configFormData) ?? {};
        if (nodeData.modelSelector) {
          delete configData.model;
          delete configData.modelId;
        }
        // Imported plugin nodes may omit the mode. A blank connector is the
        // only case where the message-channel editor should be the default.
        if (node.type === 'CONNECTOR' && nodeData.connectorId) configData.connectorMode = 'CONNECTOR_ACTION';
        // Imported TOOL graphs can specify a result key without designer output metadata.
        if (node.type === 'TOOL' && nodeData.outputKey) configData.output[0].name = nodeData.outputKey;
        nodeData.id = node.id;
        const newData = deepMerge(configData, nodeData);
        Object.assign(node.data, newData);
      }
    }
  },
  getOutputItem(data: any, name: string, nodeType?: string) {
    const outputList = this.getOutputList(data, nodeType);
    const findRecursively = (items: any[]): any => {
      if (!items) {
        return [];
      }
      for (const item of items) {
        if (item.name === name) {
          return item;
        }
        if (item.children && Array.isArray(item.children)) {
          const found = findRecursively(item.children);
          if (found) return found;
        }
      }
      return undefined;
    };

    return findRecursively(outputList);
  },
  getOutputList: (data: any, nodeType?: string) => {
    const outputList = [];
    if (!data) {
      return [];
    }

    if (data.iterationEnabled || data.iterationItemActive) {
      return [data.iterationItemSchema || { name: 'item', type: 'object', label: '当前项', children: [] },
        { name: 'index', type: 'number', label: '当前索引' }];
    }
    if (data.agentSource) return agentOutputs(data);
    if (data.assignment && data.execution && data.taskType) return organizationOutputs(data);
    if (data.triggersEnabled) {
      // START connector outputs must be available even before its config panel
      // has ever been opened; all downstream variable pickers call this path.
      synchronizeStartTriggerOutputs(data);
    }
    if (data.structOutput && data.structOutputEnabled) {
      outputList.push(...data.structOutput?.data);
    } else if (data.output && Array.isArray(data.output)) {
      outputList.push(...data.output);
    }
    if (data.triggersEnabled && !data.structOutputEnabled) {
      outputList.push(...data.structOutput?.data);
    }
    if (Array.isArray(data.variables) && (nodeType === 'START' || (!nodeType &&
      (Array.isArray(data.sysVariables) || data.invocation?.version === 1)))) {
      for (const field of data.variables) {
        const index = outputList.findIndex(item => item.name === field.name);
        if (index < 0) outputList.push(field);
        else outputList[index] = { ...outputList[index], ...field };
      }
    }
    return outputList;
  },
  getVariableLabel(variableSelector: any[]) {
    if (!variableSelector || variableSelector.length === 0) {
      return '';
    }
    // Resolve Pinia only when a component invokes this method. Resolving the
    // store at module evaluation time runs before a host can call
    // `app.use(pinia)` and makes importing the component library fail.
    const workflowStore = useWorkflowStore();
    const list = variableSelector;
    const node = workflowStore.getNodeById(list[0]);
    const labels = [];
    if (node && node.data) {
      labels.push(node.data.label);
    }
    for (let i = 1; i < list.length; i++) {
      const v = list[i];
      const item = this.getOutputItem(node.data, v, node.type);
      if (item) {
        labels.push(item.label || item.description || item.name);
      }
    }
    return labels.join('.');
  },
  splitExpressions(input: string) {
    const result: any[] = [];
    if (!input) {
      return result;
    }

    // 定义匹配 {{#...#}} 格式的正则表达式
    const pattern = /\{\{#.*?#\}\}/g;
    let lastEnd = 0;
    let match;

    while ((match = pattern.exec(input)) !== null) {
      // 添加表达式左侧的文本
      const left = input.substring(lastEnd, match.index);
      if (left) {
        result.push(left);
      }

      // 添加表达式本身
      const expression = match[0];
      result.push(expression);

      lastEnd = pattern.lastIndex;
    }

    // 添加最后一个表达式右侧的剩余文本
    const right = input.slice(Math.max(0, lastEnd));
    if (right) {
      result.push(right);
    }

    return result;
  },
};
