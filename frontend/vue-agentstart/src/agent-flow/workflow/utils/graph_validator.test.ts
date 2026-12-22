import { describe, expect, it } from 'vitest';
import { validateWorkflowGraph } from './graph_validator';

const node = (id: string, type: string, data: Record<string, unknown> = {}) => ({ id, type, data });

describe('validateWorkflowGraph', () => {
  it('requires a prompt on video generation plugins, including model-only configurations', () => {
    const check = (data: Record<string, unknown>) => validateWorkflowGraph({
      nodes: [node('s', 'START'), node('video', 'CONNECTOR', {
        provider: 'plugin', connectorId: 'media.video', actionId: 'generate', ...data,
      }), node('e', 'END')],
      edges: [{ source: 's', target: 'video' }, { source: 'video', target: 'e' }],
    });
    expect(check({ inputs: { model: { modelType: 'VIDEO' } } })).toMatchObject([
      { code: 'video_prompt_required', nodeId: 'video' },
    ]);
    expect(check({ inputs: { prompt: '  ' }, inputField: 'input', inputText: 'other' })[0].code)
      .toBe('video_prompt_required');
    expect(check({ inputs: { prompt: '{{#s.query#}}' } })).toEqual([]);
    expect(check({ inputField: 'prompt', inputText: '{{#s.query#}}' })).toEqual([]);
    expect(check({ connectorId: 'media.compose', actionId: 'compose' })).toEqual([]);
  });

  it('rejects cycles before publish', () => {
    const issues = validateWorkflowGraph({
      nodes: [node('s', 'START'), node('a', 'LLM'), node('e', 'END')],
      edges: [{ source: 's', target: 'a' }, { source: 'a', target: 'e' }, { source: 'e', target: 'a' }],
    });
    expect(issues.map((issue) => issue.code)).toContain('cycle_detected');
  });

  it('requires an input array and an executable iteration subgraph', () => {
    const issues = validateWorkflowGraph({
      nodes: [node('s', 'START'), node('loop', 'ITERATION'), node('e', 'END')],
      edges: [{ source: 's', target: 'loop' }, { source: 'loop', target: 'e' }],
    });
    expect(issues.map(issue => issue.code)).toEqual(expect.arrayContaining(['iteration_input_required', 'iteration_graph_required']));
  });

  it('validates nested output references and unsupported asynchronous waits', () => {
    const issues = validateWorkflowGraph({
      nodes: [node('s', 'START'), node('loop', 'ITERATION', {
        inputList: 's.items', outputField: 'missing', subGraph: {
          nodes: [node('cs', 'START'), node('wait', 'WAIT_EVENT', { correlationKey: 'test' }), node('ce', 'END')],
          edges: [{ source: 'cs', target: 'wait' }, { source: 'wait', target: 'ce' }],
        },
      }), node('e', 'END')],
      edges: [{ source: 's', target: 'loop' }, { source: 'loop', target: 'e' }],
    });
    expect(issues.map(issue => issue.code)).toEqual(expect.arrayContaining(['iteration_output_missing', 'nested_async_not_supported']));
  });

  it('validates durable wait node contracts', () => {
    const issues = validateWorkflowGraph({
      nodes: [node('s', 'START'), node('w', 'WAIT_EVENT'), node('z', 'SLEEP_UNTIL', { delayMillis: 0 }), node('e', 'END')],
      edges: [{ source: 's', target: 'w' }, { source: 'w', target: 'z' }, { source: 'z', target: 'e' }],
    });
    expect(issues.map((issue) => issue.code)).toEqual(expect.arrayContaining(['correlation_key_required', 'sleep_schedule_invalid']));
  });
});
