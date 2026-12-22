import { flushPromises, mount } from '@vue/test-utils';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { defineComponent, h } from 'vue';
import type { AgentStartClient, EvalRun, EvalSet, EvaluationsNamespace } from '../client';
import type { HttpCore } from '../client/core';
import { createEvaluationsNamespace } from '../client/evaluations';
import { caseTitle, importCases } from './data';
import { exampleRun, exampleSet } from './example';
import type { EvaluationContext } from './launch';
import PlanEditor from './PlanEditor.vue';
import CaseEditor from './CaseEditor.vue';
import RunReport from './RunReport.vue';

const multiTurn = {
  caseKey:'history', input:{ turns:['我是本科生，能借几本书？','可以续借吗？'], query:'续借几天？' },
  expected:{ app:{ priorTurns:[{answerContains:['本']},{}], answerContains:['30天'] } },
};

describe('evaluation cases', () => {
  const query = { caseKey:'a', input:{ query:'How long?' }, expected:{ retrieval:{ mode:'ANSWERABLE', evidenceIds:['s1'] } } };
  const workflow = {
    caseKey:'b', input:{ variables:{ genre:'fiction' } },
    expected:{ app:{ outputEquals:{ '/days':30, '/renewable':true, '/title':null } } },
  };
  it('accepts JSONL, arrays and case envelopes without converting typed values', () => {
    expect(importCases([query, workflow].map(row=>JSON.stringify(row)).join('\r\n\n'))).toEqual([query, workflow]);
    expect(importCases(JSON.stringify([workflow]))).toEqual([workflow]);
    const [row] = importCases(JSON.stringify({ cases:[workflow] }));
    expect(caseTitle(row!)).toContain('fiction');
  });

  it('migrates old RAG labels without treating supplied citations as output', () => {
    const migrated = importCases(JSON.stringify({ cases:[
      {id:'a',query:'How long?',relevantSegmentIds:['s1'],citedSegmentIds:['s2']},
      {id:'b',query:'Where?',noAnswerExpected:true},
    ] }));
    expect(migrated[0]).toEqual(query);
    expect(migrated[1]?.expected.retrieval).toEqual({ mode:'UNANSWERABLE',evidenceIds:[] });
  });

  it('rejects ambiguous retrieval labels, existing or repeated keys and malformed lines', () => {
    expect(()=>importCases(JSON.stringify(query), ['a'])).toThrow('重复');
    expect(()=>importCases(JSON.stringify([query, query]))).toThrow('第 2 条');
    expect(()=>importCases(JSON.stringify(query)+'\n\n{')).toThrow('第 3 行');
    expect(()=>importCases(JSON.stringify(query)+'\nnull')).toThrow('第 2 条');
    expect(()=>importCases(JSON.stringify({...query,expected:{retrieval:{mode:'ANSWERABLE'}}}))).toThrow('证据');
    expect(()=>importCases(JSON.stringify({...workflow,expected:{app:{outputEquals:{days:30}}}}))).toThrow('JSON Pointer');
  });

  it('provides separate offline observations for every example', () => {
    const keys = exampleSet().cases.map(c=>c.caseKey).sort();
    for (const which of ['baseline','candidate'] as const) {
      expect(Object.keys(exampleRun(which).observations).sort()).toEqual(keys);
    }
    expect(exampleRun('baseline')).not.toEqual(exampleRun('candidate'));
  });

  it('validates the number and order of user prompts and the shape of prior turn assertions',()=>{
    const read=(turns:unknown,priorTurns:unknown)=>importCases(JSON.stringify({
      ...multiTurn, input:{...multiTurn.input,turns}, expected:{app:{priorTurns}},
    }));
    expect(importCases(JSON.stringify(multiTurn))).toEqual([multiTurn]);
    expect(()=>read([' '],[{}])).toThrow('1 至 8');
    expect(()=>read(new Array(9).fill('问'),[])).toThrow('1 至 8');
    expect(()=>read(['问'],[])).toThrow('数量一致');
    expect(()=>read(['问'],[{priorTurns:[{}]}])).toThrow('嵌套');
  });

  it('encodes identifiers and persists the draft revision through the platform client',async () => {
    const request = vi.fn();
    const api = createEvaluationsNamespace({request} as unknown as HttpCore);
    await api.freeze('set/a',3);
    expect(request).toHaveBeenCalledWith('/eval/sets/set%2Fa/versions',{method:'POST',body:'{"revision":3}'});
    await api.compare('run/b','r+1');
    expect(request).toHaveBeenCalledWith('/eval/runs/run%2Fb/compare?baselineId=r%2B1');
  });
});

const ModalStub = defineComponent({
  props:{open:Boolean},emits:['ok'],
  setup(props,{emit,slots}) {
    return ()=>props.open ? h('div', [slots.default?.(),slots.footer?.() ?? h('button',{class:'ok',onClick:()=>emit('ok')},'确认')]) : null;
  },
});
const global = {stubs:{AsModal:ModalStub}};
const cleanups: (()=>void)[] = [];
afterEach(()=>{cleanups.splice(0).forEach(cleanup=>cleanup());});

describe('multi-turn cases',()=>{
  it('edits earlier prompts and assertions from the case form',async()=>{
    const wrapper=mount(CaseEditor,{
      props:{client:{} as AgentStartClient,row:multiTurn,taken:[]},global,
    });
    cleanups.push(()=>wrapper.unmount());
    const turns=['我是研究生，每次可以借几本？'];
    const priorTurns=[{answerContains:['本'],forbiddenTools:['write']}];
    await wrapper.get('[aria-label="输入扩展"]').setValue(JSON.stringify({turns}));
    await wrapper.get('[aria-label="其他应用断言"]').setValue(JSON.stringify({priorTurns}));
    await wrapper.findAll('button').find(b=>b.text()==='加入草稿')!.trigger('click');
    expect(wrapper.emitted('save')?.[0]?.[0]).toMatchObject({
      input:{turns,query:multiTurn.input.query},
      expected:{app:{priorTurns,answerContains:['30天']}},
    });
  });

  it('shows earlier prompts, assertions and actual responses next to the final answer',async()=>{
    const source={id:'r',status:'COMPLETED',plan:{targetType:'OFFLINE'}} as EvalRun;
    const row={id:'item',caseKey:multiTurn.caseKey,testCase:multiTurn,status:'COMPLETED',
      observation:{answer:'30天',priorTurns:[{answer:'最多 8 本'},{answer:'支持续借'}]}};
    const api={getRun:vi.fn().mockResolvedValue(source),items:vi.fn().mockResolvedValue([row])} as unknown as EvaluationsNamespace;
    const wrapper=mount(RunReport,{props:{source,runs:[],api},global});
    cleanups.push(()=>wrapper.unmount());
    await flushPromises();
    const prior=wrapper.findAll('details').find(e=>e.text().includes('先行对话'))!;
    expect(prior.text()).toContain('第 1 轮 · 我是本科生');
    expect(prior.text()).toContain('answerContains');
    expect(prior.text()).toContain('最多 8 本');
    expect(prior.text()).toContain('支持续借');
    expect(wrapper.text()).toContain('最后一轮');
  });
});

function setupEditor(context?: EvaluationContext) {
  const api = {
    version:vi.fn().mockResolvedValue(exampleSet()),
    contract:vi.fn().mockResolvedValue({inputs:[{variable:'question'}],outputs:[{variable:'days'}]}),
    validate:vi.fn().mockResolvedValue({planHash:'abc',plannedCount:5,chargeable:true,warnings:[]}),
    start:vi.fn().mockResolvedValue({id:'run-1'}),
  };
  const client = {
    evaluations:api,
    knowledge:{listDatasets:vi.fn().mockResolvedValue([{id:'kb',name:'知识库'}])},
    agents:{list:vi.fn().mockResolvedValue([{id:'app-1',name:'服务台',mode:'chatflow'}])},
    workflows:{listByApp:vi.fn().mockResolvedValue([{id:'saved',version:'1'}])},
  } as unknown as AgentStartClient;
  const sets = [{name:'set',versions:[{id:'v1',caseCount:5,version:1}]}] as EvalSet[];
  const wrapper = mount(PlanEditor,{props:{client,sets,runs:[],context},global});
  cleanups.push(()=>wrapper.unmount());
  const button = (text:string)=>wrapper.findAll('button').find(b=>b.text()===text)!;
  return {api,wrapper,button};
}

describe('experiment preflight',()=>{
  it('uses the selected knowledge base and forwards evidence mappings without starting a run',async()=>{
    const {api,wrapper,button}=setupEditor({datasetId:'kb'});
    await flushPromises();
    const evidenceMap = {'loan-u':'s1'};
    await wrapper.get('[aria-label="字段映射"]').setValue(JSON.stringify({evidenceMap}));
    await button('预检').trigger('click');
    await flushPromises();
    expect(api.validate).toHaveBeenCalledWith(expect.objectContaining({targetType:'RAG',datasetId:'kb',evidenceMap,maxCalls:1000}));
    expect(api.start).not.toHaveBeenCalled();
  });

  it('infers a chatflow from the app launcher, previews the contract and maps variables',async()=>{
    const {api,wrapper,button}=setupEditor({appId:'app-1'});
    await flushPromises();
    await button('查看输入输出契约').trigger('click');
    await flushPromises();
    const target={targetType:'CHATFLOW',appId:'app-1',targetVersionId:'draft'};
    expect(api.contract).toHaveBeenCalledWith(expect.objectContaining(target));
    expect(wrapper.text()).toContain('question');
    const inputMap = {question:'query'};
    await wrapper.get('[aria-label="字段映射"]').setValue(JSON.stringify({inputMap}));
    await button('预检').trigger('click');
    await flushPromises();
    expect(api.validate).toHaveBeenCalledWith(expect.objectContaining({...target,inputMap}));
    expect(api.start).not.toHaveBeenCalled();
  });

  it('invalidates a changed plan, explicitly confirms charges and binds the checked hash',async()=>{
    const {api,wrapper,button}=setupEditor();
    await flushPromises();
    expect(api.start).not.toHaveBeenCalled();
    await button('填入模拟基线').trigger('click');
    await button('预检').trigger('click');
    await flushPromises();
    expect(button('开始评测').attributes('disabled')).toBeDefined();
    await button('填入模拟候选').trigger('click');
    expect(button('开始评测')).toBeUndefined();
    await button('预检').trigger('click');
    await flushPromises();
    expect(api.validate).toHaveBeenCalledTimes(2);
    expect(api.start).not.toHaveBeenCalled();
    const confirm = wrapper.get('[role="status"] .ev-check');
    await confirm.get('button, input').trigger('click');
    await button('开始评测').trigger('click');
    await flushPromises();
    expect(api.start).toHaveBeenCalledWith(expect.objectContaining({
      planHash:'abc',requestId:expect.any(String),versionId:'v1',observations:exampleRun('candidate').observations,
    }));
    expect(wrapper.emitted('start')).toEqual([[{id:'run-1'}]]);
  });

  it('requires independent offline observations for repeated trials',async()=>{
    const {api,wrapper,button}=setupEditor();
    await flushPromises();
    await button('填入模拟候选').trigger('click');
    await wrapper.get('[aria-label="调用上限"]').setValue('0');
    await wrapper.get('[aria-label="每题重复次数"]').setValue('2');
    await button('预检').trigger('click');
    await flushPromises();
    expect(wrapper.text()).toContain('2 条独立执行记录');
    expect(api.validate).not.toHaveBeenCalled();
    const repeated=Object.fromEntries(Object.entries(exampleRun('candidate').observations).map(([key,value])=>[
      key,[value,exampleRun('baseline').observations[key]],
    ]));
    await wrapper.get('[aria-label="执行记录"]').setValue(JSON.stringify(repeated));
    await button('预检').trigger('click');
    await flushPromises();
    expect(api.validate).toHaveBeenCalledWith(expect.objectContaining({repeats:2,observations:repeated,maxCalls:0}));
  });

  it('rescores saved observations without calling a previous judge unless selected',async()=>{
    const source={
      id:'r',status:'COMPLETED',plan:{targetType:'OFFLINE',judge:{modelId:'test',rubric:'test'},topK:2,repeats:1},
      summary:{total:5,calibration:{reviewed:3,machineAgreed:2,machineCount:3,judgeAgreed:1,judgeCount:2}},
    } as EvalRun;
    const rescore=vi.fn().mockResolvedValue({id:'r2'});
    const api={getRun:vi.fn().mockResolvedValue(source),items:vi.fn().mockResolvedValue([]),rescore} as unknown as EvaluationsNamespace;
    const wrapper=mount(RunReport,{props:{source,runs:[],api},global});
    cleanups.push(()=>wrapper.unmount());
    await flushPromises();
    expect(wrapper.text()).toContain('自动判分 2 / 3');
    expect(wrapper.text()).toContain('模型裁判 1 / 2');
    await wrapper.findAll('button').find(b=>b.text()==='重新评分')!.trigger('click');
    expect(wrapper.text()).toContain('额外费用');
    await wrapper.get('.ok').trigger('click');
    await flushPromises();
    expect(rescore).toHaveBeenCalledWith('r',expect.objectContaining({judge:null}));
    expect(wrapper.emitted('start')).toEqual([[{id:'r2'}]]);
  });
});
