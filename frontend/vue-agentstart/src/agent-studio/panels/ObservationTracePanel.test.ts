import { mount, flushPromises } from '@vue/test-utils';
import { describe, it, expect, vi } from 'vitest';
import ObservationTracePanel from './ObservationTracePanel.vue';
const root = { id: 'root', trace_id: 'root', dotted_order: 'root', name: 'workflow', run_type: 'chain', start_time: '2026-12-07T00:00:00Z', end_time: '2026-12-07T00:00:02Z', extra: { metadata: { 'agentstart.status': 'success' } }, inputs: { question: 'q' }, outputs: { text: 'a' }, events: [] };
const llm = { ...root, id: 'llm', parent_run_id: 'root', dotted_order: 'root.llm', name: 'model', run_type: 'llm', inputs: { messages: [{ role: 'system', content: '完整知识'.repeat(5000) }, { role: 'user', content: 'question' }] }, outputs: { messages: [{ role: 'assistant', content: 'answer' }] }, events: [{ name: 'new_token', time: '2026-12-07T00:00:00.100Z', kwargs: {} }] };
describe('unified observation traces', () => {
 it('distinguishes the query source from all parallel OTLP destinations and keeps queries app-scoped', async () => {
   const exporters = ['local', 'agentstart', 'otlp', 'langsmith'].map(type => ({
     type, name: type, pending: 0, sentSpans: 5, failedBatches: 0, droppedSpans: 0,
   }));
   const trace = '0123456789abcdef0123456789abcdef';
   const span = '0123456789abcdef';
   const api = {
     fetchObservationDeliveryStatus: vi.fn().mockResolvedValue({ querySource: 'local', exporters }),
     fetchObservationTraces: vi.fn().mockResolvedValue({ items: [root], total: 1 }),
     fetchObservationTrace: vi.fn().mockResolvedValue([
       { ...root, extra: { metadata: { 'otel.trace_id': trace, 'otel.span_id': span } } }, llm,
     ]),
   };
   const wrapper = mount(ObservationTracePanel, { props: { appId: 'app', api } });
   try {
     await flushPromises();
     expect(wrapper.text()).toContain('运行记录来源 · 本地 OTLP 存储');
     const section = wrapper.get('[aria-label="OTLP 追踪投递"]');
     expect(section.text()).toContain('并行投递至 4 个目标');
     expect(section.text()).toContain('包含运行中快照');
     expect(section.findAll('.export-row strong').map(row => row.text())).toEqual([
       'local · 本地 OTLP 存储', 'agentstart · 自建 OTLP 采集器', 'otlp · OTLP', 'langsmith · LangSmith',
     ]);
     await wrapper.get('.observation-root').trigger('click');
     await flushPromises();
     expect(api.fetchObservationTrace).toHaveBeenCalledWith('app', root.trace_id);
     expect(wrapper.findAll('.observation-meta code').map(id => id.text())).toEqual([trace, span]);
     await wrapper.findAll('[role=treeitem]')[1]!.trigger('click');
     expect(wrapper.get('.observation-meta').text()).not.toContain('OTLP');
   } finally { wrapper.unmount(); }
 });
 it('keeps delivery visible with no query source and resumes queries when a collector becomes available', async () => {
   const exporters = [{ type: 'otlp', name: 'remote', pending: 0, sentSpans: 2, failedBatches: 0, droppedSpans: 0 }];
   const api = {
     fetchObservationDeliveryStatus: vi.fn().mockResolvedValueOnce({ querySource: 'none', exporters })
       .mockResolvedValueOnce({ querySource: 'none', exporters }).mockResolvedValue({ querySource: 'agentstart', exporters }),
     fetchObservationTraces: vi.fn().mockRejectedValueOnce(new Error('query disabled')).mockResolvedValue({ items: [root], total: 1 }),
   };
   const wrapper = mount(ObservationTracePanel, { props: { appId: 'app', api } });
   try {
     await flushPromises();
     expect(wrapper.text()).toContain('本地追踪未启用');
     expect(wrapper.find('[role=alert]').exists()).toBe(false);
     expect(wrapper.find('.observation-layout').exists()).toBe(false);
     expect(wrapper.get('.export-row').text()).toContain('remote · OTLP');
     expect(wrapper.text()).not.toContain('快照');
     await wrapper.get('.observation-actions button').trigger('click');
     await flushPromises();
     expect(api.fetchObservationTraces).toHaveBeenCalledTimes(1);
     await wrapper.get('.observation-actions button').trigger('click');
     await flushPromises();
     expect(wrapper.text()).toContain('运行记录来源 · 自建 OTLP 采集器');
     expect(wrapper.find('.observation-root').exists()).toBe(true);
     expect(api.fetchObservationTraces).toHaveBeenCalledTimes(2);
   } finally { wrapper.unmount(); }
 });
 it('shows per-target process health without exposing destination URLs, headers or raw errors', async () => {
   const api = {
     fetchObservationTraces: vi.fn().mockResolvedValue({ items: [root], total: 1 }),
     fetchObservationDeliveryStatus: vi.fn().mockResolvedValueOnce({
       pending: 1, lastError: 'https://local.example',
       exporters: [
         { type: 'otlp', name: 'central', pending: 0, sentSpans: 20, failedBatches: 0, droppedSpans: 0 },
         { type: 'langsmith', name: 'ops', pending: 2, sentSpans: 18, failedBatches: 1, droppedSpans: 3,
           url: 'https://external.example', headers: { authorization: 'test-secret' }, lastError: 'https://error.example' },
       ],
     }).mockRejectedValueOnce(new Error('https://failure.example')).mockResolvedValue({ pending: 0 }),
   };
   const wrapper = mount(ObservationTracePanel, { props: { appId: 'app', api } });
   try {
     await flushPromises();
     expect(api.fetchObservationDeliveryStatus).toHaveBeenCalledWith('app');
     expect(wrapper.text()).toContain('整个服务进程');
     const [otlp, langsmith] = wrapper.findAll('.export-row');
     expect(otlp!.text()).toContain('central · OTLP');
     expect(otlp!.text()).toContain('已发送 20 个 Span');
     expect(langsmith!.text()).toContain('ops · LangSmith');
     expect(langsmith!.text()).toContain('投递异常');
     expect(langsmith!.text()).toContain('待发送 2');
     expect(langsmith!.text()).toContain('失败 1 批');
     expect(langsmith!.text()).toContain('丢弃 3 个 Span');
     expect(wrapper.html()).not.toMatch(/https:|test-secret/);
     await wrapper.get('.observation-actions button').trigger('click');
     await flushPromises();
     expect(wrapper.text()).toContain('暂时无法读取追踪投递状态');
     expect(wrapper.text()).not.toContain('failure.example');
     expect(wrapper.find('.exporters').exists()).toBe(false);
     expect(wrapper.find('.observation-root').exists()).toBe(true);
     await wrapper.get('.observation-actions button').trigger('click');
     await flushPromises();
     expect(wrapper.find('.exporters').exists()).toBe(false);
     expect(wrapper.find('[role="status"]').exists()).toBe(false);
   } finally { wrapper.unmount(); }
 });
 it('loads app-scoped runs, renders hierarchy, full IO and first-token timing', async () => { const api = { fetchObservationTraces: vi.fn().mockResolvedValue({ items: [root], total: 1, limit: 20, offset: 0 }), fetchObservationTrace: vi.fn().mockResolvedValue([root, llm]) }; const wrapper=mount(ObservationTracePanel,{props:{appId:'app',api}});try{await flushPromises();expect(api.fetchObservationTraces).toHaveBeenCalledWith('app',{limit:20,offset:0,status:undefined});await wrapper.get('.observation-root').trigger('click');await flushPromises();const nodes=wrapper.findAll('[role=treeitem]');expect(nodes).toHaveLength(2);await nodes[1].trigger('click');const payloads=wrapper.findAll('.observation-payloads pre');expect(JSON.parse(payloads[0].text())).toEqual(llm.inputs);expect(JSON.parse(payloads[1].text())).toEqual(llm.outputs);expect(wrapper.text()).toContain('100 ms');expect(nodes[1].attributes('aria-level')).toBe('2');}finally{wrapper.unmount();} });
 it('displays fetch failures and recovers through refresh',async()=>{const api={fetchObservationTraces:vi.fn().mockRejectedValueOnce(new Error('collector offline')).mockResolvedValue({items:[root],total:1})};const wrapper=mount(ObservationTracePanel,{props:{appId:'app',api}});try{await flushPromises();expect(wrapper.get('[role=alert]').text()).toContain('collector offline');await wrapper.get('.observation-actions button').trigger('click');await flushPromises();expect(wrapper.find('[role=alert]').exists()).toBe(false);expect(wrapper.findAll('.observation-root')).toHaveLength(1);}finally{wrapper.unmount();}});
 it('ignores late results after the app changes',async()=>{let resolveOld:(value:any)=>void=()=>{};const api={fetchObservationTraces:vi.fn().mockImplementationOnce(()=>new Promise(resolve=>{resolveOld=resolve;})).mockResolvedValue({items:[],total:0})};const wrapper=mount(ObservationTracePanel,{props:{appId:'old',api}});try{await wrapper.setProps({appId:'new'});await flushPromises();resolveOld({items:[root],total:1});await flushPromises();expect(wrapper.findAll('.observation-root')).toHaveLength(0);}finally{wrapper.unmount();}});
});
