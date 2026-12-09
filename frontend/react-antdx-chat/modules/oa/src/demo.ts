import type { OaService, OaSnapshot } from './types';
import { shanghaiDay } from './model';
export function createDemoSnapshot(now = new Date()): OaSnapshot {
  const day = shanghaiDay(now);
  const at = (time: string) => `${day}T${time}:00+08:00`;
  return {
    mode: 'demo', sourceName: 'OA 演示空间', fetchedAt: now.toISOString(),
    items: [
      { id: 'BX-2026-0186', title: '华东客户走访 · 差旅费用报销', category: 'expense', relation: 'pending', status: 'pending', initiator: '林晓', department: '市场运营部', node: '部门负责人审批', summary: '客户走访产生的交通与住宿费用，等待部门负责人核对。完整费用明细及票据请在 OA 查看。', updatedAt: at('09:12'), dueAt: at('16:00') },
      { id: 'CG-2026-0092', title: '设计团队外接显示器采购申请', category: 'purchase', relation: 'pending', status: 'pending', initiator: '陈一鸣', department: '产品设计部', node: '预算负责人确认', summary: '设计团队申请补充办公设备，等待预算负责人确认采购需求。', updatedAt: at('08:50'), dueAt: at('18:00') },
      { id: 'QJ-2026-0231', title: '周五下午调休申请', category: 'leave', relation: 'pending', status: 'pending', initiator: '周可', department: '产品设计部', node: '直属主管审批', summary: '已安排工作交接，调休时间和交接说明请前往 OA 核对。', updatedAt: at('08:35') },
      { id: 'CC-2026-0078', title: '深圳合作伙伴交流出差申请', category: 'travel', relation: 'pending', status: 'pending', initiator: '许言', department: '业务发展部', node: '部门负责人审批', summary: '申请前往深圳参加合作伙伴交流，等待确认行程与预算。', updatedAt: at('08:20') },
      { id: 'BX-2026-0172', title: '十一月项目交流费用报销', category: 'expense', relation: 'applications', status: 'processing', initiator: '我', department: '产品设计部', node: '财务复核', summary: '部门审批已完成，目前等待财务核对费用凭证。', updatedAt: at('09:00') },
      { id: 'CC-2026-0071', title: '杭州产品共创工作坊出差', category: 'travel', relation: 'applications', status: 'processing', initiator: '我', department: '产品设计部', node: '部门负责人审批', summary: '出差申请已提交，等待部门负责人审批。', updatedAt: at('08:40') },
      { id: 'KQ-2026-0128', title: '周一上班考勤补卡', category: 'attendance', relation: 'applications', status: 'returned', initiator: '我', department: '产品设计部', node: '待补充说明', summary: '需要补充到岗说明，请前往 OA 修改后重新提交。', updatedAt: at('08:10') },
      { id: 'QJ-2026-0203', title: '个人年假申请', category: 'leave', relation: 'applications', status: 'completed', initiator: '我', department: '产品设计部', node: '流程结束', summary: '年假申请审批已完成。', updatedAt: at('08:00') },
      { id: 'TZ-2026-0056', title: '关于年度体检预约安排的通知', category: 'notice', relation: 'copied', status: 'unread', initiator: '人力资源部', department: '人力资源部', node: '抄送待阅', summary: '年度体检预约已开放，请前往 OA 查看预约时间及办理方式。', updatedAt: at('09:20') },
      { id: 'TZ-2026-0054', title: '十二月办公区域维护安排', category: 'notice', relation: 'copied', status: 'read', initiator: '行政服务中心', department: '行政部', node: '已阅', summary: '办公区域维护期间的工位及会议室安排，请以 OA 通知为准。', updatedAt: at('08:05') },
    ],
    events: [
      { id: 'meeting-1', title: '产品设计周例会', startAt: at('10:00'), endAt: at('10:45'), location: '三楼 · 青松会议室', kind: 'meeting' },
      { id: 'focus-1', title: '方案评审与专注时间', startAt: at('14:00'), endAt: at('15:00'), location: '个人日程', kind: 'focus' },
      { id: 'deadline-1', title: '差旅费用审批截止', startAt: at('16:00'), endAt: at('16:00'), location: '关联待办 · BX-2026-0186', kind: 'deadline' },
    ],
    shortcuts: [
      { id: 'leave', label: '我要请假', description: '年假、调休与事假', category: 'leave' },
      { id: 'expense', label: '费用报销', description: '差旅及日常费用', category: 'expense' },
      { id: 'travel', label: '出差申请', description: '行程与出差预算', category: 'travel' },
      { id: 'attendance', label: '考勤补卡', description: '补充个人考勤记录', category: 'attendance' },
      { id: 'purchase', label: '办公采购', description: '设备与办公用品', category: 'purchase' },
      { id: 'notice', label: '个人通知', description: '查看与我相关的通知', category: 'notice' },
    ],
  };
}
export const demoOaService: OaService = { async load(signal) { signal?.throwIfAborted(); return createDemoSnapshot(); } };
