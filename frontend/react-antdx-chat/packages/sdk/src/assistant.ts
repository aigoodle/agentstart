import { useSyncExternalStore } from 'react';
import { createId } from './id';

export type AssistantStatus = 'pending' | 'working' | 'completed' | 'returned';
export interface AssistantRecord { id: string; actor: string; text: string; at: string }
export interface AssistantTask {
  id: string; title: string; project: string; sender: string; agent: string;
  kind: 'confirmation' | 'solution'; status: AssistantStatus; unread: boolean;
  summary: string; reason: string; deadline: string; document: string;
  fields: [string, string][]; draft: string; records: AssistantRecord[];
}
interface AssistantState { tasks: AssistantTask[]; noticeId: string | null; storageFailed: boolean }
const key = 'agentstart.assistant.demo.v1';
const at = () => new Date().toISOString();
const record = (actor: string, text: string): AssistantRecord => ({ id: createId(), actor, text, at: at() });
function seed(): AssistantTask[] {
  return [
    { id: 'purchase-042', title: '确认紧急补货方案', project: '华东交付保障', sender: '林悦', agent: '林悦的采购助理', kind: 'confirmation', status: 'pending', unread: true,
      summary: '物料 M-204 库存不足。采购助理已整理两家供应商报价，需要你确认交付方案后，继续安排采购。', reason: '你负责该项目的供应链协调，具备供应商评估与采购决策能力。', deadline: '接收后 2 小时内', document: '采购方案单 CG-2026-042', fields: [['需求物料', 'M-204 伺服驱动器'], ['补货数量', '120 件'], ['推荐供应商', '苏州恒川自动化'], ['方案金额', '¥ 38,400.00'], ['预计交付', '确认后 3 个工作日'], ['备选方案', '原供应商：¥ 36,000 / 7 个工作日']], draft: '', records: [record('库存分析 Agent', '发现物料缺口，生成补货需求。'), record('林悦的采购助理', '完成报价对比，请你确认交付方案。')] },
    { id: 'device-018', title: '补充设备异常的处理方案', project: '客户 A · 设备交付', sender: '陈默', agent: '陈默的现场助理', kind: 'solution', status: 'pending', unread: true,
      summary: '现场已上传设备日志，重启后仍出现间歇性停机。需要你结合日志给出排查路径和解决方案。', reason: '你参与过该型号设备调试，拥有设备诊断与跨团队协调经验。', deadline: '接收后 4 小时内', document: '设备异常单 SB-2026-018', fields: [['设备型号', 'DX-800 装配工作站'], ['异常现象', '运行约 20 分钟后停机'], ['已做排查', '重启、检查电源与线路'], ['日志摘要', 'E-302 总线通信超时，多次重连'], ['协作人员', '陈默 · 现场工程师'], ['交付要求', '原因假设、排查步骤、恢复建议']], draft: '', records: [record('陈默', '现场重启未解决问题，已补充日志。'), record('协同中心', '根据设备调试经验，将方案任务分配给你。')] },
    { id: 'schedule-009', title: '复核产线调整的影响范围', project: '生产排程优化', sender: '王宁', agent: '王宁的排程助理', kind: 'solution', status: 'working', unread: false,
      summary: '2 号产线计划检修，需要评估订单转线对交期的影响，并补充可行的调整方案。', reason: '你负责生产协调，熟悉跨产线排程与交期管理。', deadline: '接收后 1 个工作日内', document: '排程协作单 PC-2026-009', fields: [['涉及产线', '2 号线 → 3 号线'], ['受影响订单', 'SO-089 / SO-093'], ['检修时长', '预计 6 小时'], ['交付要求', '影响范围及替代安排']], draft: '建议优先将 SO-089 转至 3 号线，SO-093 待检修结束后恢复。需要进一步核实换线准备时间。', records: [record('王宁的排程助理', '已提交初步转线建议。'), record('我', '已接单，正在核对交期。')] },
    { id: 'contract-006', title: '确认客户交付清单', project: '客户 B · 项目验收', sender: '许知', agent: '许知的项目助理', kind: 'confirmation', status: 'completed', unread: false,
      summary: '已完成交付清单复核，确认结果已在本地演示中记录。', reason: '你是该项目交付负责人。', deadline: '已按时处理', document: '交付确认单 JF-2026-006', fields: [['交付内容', '设备、安装记录、培训资料'], ['核对结果', '清单齐全'], ['后续环节', '项目验收']], draft: '', records: [record('许知的项目助理', '交付材料已整理，请确认。'), record('我', '已确认清单齐全，建议进入验收环节。')] },
  ];
}
function read(): AssistantState {
  try {
    const saved = JSON.parse(localStorage.getItem(key) || 'null');
    if (saved?.version === 1 && Array.isArray(saved.tasks) && saved.tasks.length && saved.tasks.every((t: AssistantTask) => typeof t.id === 'string' && typeof t.draft === 'string' && Array.isArray(t.fields) && Array.isArray(t.records) && ['pending', 'working', 'completed', 'returned'].includes(t.status))) return { tasks: saved.tasks, noticeId: null, storageFailed: false };
  } catch { /* Invalid or unavailable storage falls back to the demo. */ }
  return { tasks: seed(), noticeId: null, storageFailed: false };
}
let state = read();
const listeners = new Set<() => void>();
function commit(next: AssistantState) {
  state = next;
  try { localStorage.setItem(key, JSON.stringify({ version: 1, tasks: state.tasks })); state = { ...state, storageFailed: false }; }
  catch { state = { ...state, storageFailed: true }; }
  listeners.forEach(fn => fn());
}
function update(id: string, change: (task: AssistantTask) => AssistantTask) { commit({ ...state, tasks: state.tasks.map(t => t.id === id ? change(t) : t) }); }
export function useAssistant() { return useSyncExternalStore(fn => { listeners.add(fn); return () => { listeners.delete(fn); }; }, () => state); }
export function markAssistantRead(id: string) { update(id, t => ({ ...t, unread: false })); }
export function dismissAssistantNotice() { state = { ...state, noticeId: null }; listeners.forEach(fn => fn()); }
export function saveAssistantDraft(id: string, draft: string) { update(id, t => ({ ...t, draft })); }
export function actOnAssistantTask(id: string, action: 'claim' | 'confirm' | 'submit' | 'return', text: string) {
  update(id, t => {
    if (t.status === 'completed' || t.status === 'returned') return t;
    const status = action === 'claim' ? 'working' : action === 'return' ? 'returned' : 'completed';
    return { ...t, status, unread: false, draft: action === 'claim' ? t.draft : '', records: [...t.records, record('我', text)] };
  });
}
export function simulateAssistantTask() {
  const task: AssistantTask = { ...seed()[1], id: `device-${createId()}`, title: '新的协作请求：设备异常排查', unread: true, records: [record('陈默的现场助理', '发送了一项新的人工协作请求，等待你处理。')] };
  commit({ ...state, tasks: [task, ...state.tasks], noticeId: task.id });
}
window.addEventListener('storage', e => {
  if (e.key === key || e.key === null) { state = read(); listeners.forEach(fn => fn()); }
});
