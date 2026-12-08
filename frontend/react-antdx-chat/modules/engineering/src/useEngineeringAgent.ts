import { useEffect, useEffectEvent, useReducer, useRef } from 'react';
import { interruptOperation, useModuleHistory } from '@agentstart/sdk/operation-history';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import { defaultQuote } from './model';
import { initialWorkflow, workflowReducer } from './workflow';
import type { WorkflowAction } from './workflow';
export default function useEngineeringAgent() {
    const { location } = useWorkspaceNavigation();
    const pageId = location.path.endsWith('quote') ? 'cad-quote' : location.path.endsWith('process') ? 'cad-process' : 'cad-extract';
    const history = useModuleHistory('engineering', pageId);
    const [state, rawDispatch] = useReducer(workflowReducer, defaultQuote, initialWorkflow);
    const recordId = useRef<string | null>(null);
    const runId = state.run?.id;
    const dispatch = (action: WorkflowAction) => {
        if ((action.type === 'cancel' || action.type === 'reset') && recordId.current) { history.cancel(recordId.current); recordId.current = null; }
        if (['analyze', 'process', 'quote', 'say'].includes(action.type)) {
            const next = workflowReducer(state, action);
            if (next !== state) {
                const label = action.type === 'say' ? action.text : action.type === 'analyze' ? '图纸特征分析' : action.type === 'process' ? '生成工艺方案' : '生成加工报价';
                const id = history.start({ title: '图纸制造 · ' + label.slice(0, 30), input: label + '\n参数：' + JSON.stringify(state.input) });
                if (next.run) recordId.current = id;
                else history.complete(id, next.messages.at(-1)?.text ?? '操作已处理。');
            }
        }
        rawDispatch(action);
    };
    const finish = useEffectEvent((id: number) => {
        if (state.run?.id !== id) return;
        const next = workflowReducer(state, { type: 'done', id });
        rawDispatch({ type: 'done', id });
        if (recordId.current) { history.complete(recordId.current, next.messages.at(-1)?.text ?? '演示操作已完成。', { input: next.input, versions: next.versions }); recordId.current = null; }
    });
    useEffect(() => {
        if (runId === undefined) return;
        const timers = [window.setTimeout(() => rawDispatch({ type: 'tick', id: runId, progress: 1 }), 650),
            window.setTimeout(() => rawDispatch({ type: 'tick', id: runId, progress: 2 }), 1400), window.setTimeout(() => finish(runId), 2300)];
        return () => timers.forEach(window.clearTimeout);
    }, [runId]);
    useEffect(() => () => { if (recordId.current) interruptOperation(recordId.current); }, []);
    return { state, dispatch };
}
