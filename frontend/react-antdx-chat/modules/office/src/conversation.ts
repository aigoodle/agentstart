import type { ConversationRuntime } from '@agentstart/sdk/conversations';
import { OfficeConversationResult as Result } from './ConversationResult';
import { executeOfficeRequest } from './workflow';
import { saveOfficeDraft } from './files';
const execute:ConversationRuntime['execute']=async({input,snapshot,initial,signal,conversationId})=>{
 if(signal.aborted)throw new DOMException('已取消','AbortError');
 const result=executeOfficeRequest(input,snapshot,initial);
 const next={...result,draft:{...result.draft,conversationId}};
 let saved=true;try{saveOfficeDraft(next.draft);}catch{saved=false;}
 return {text:snapshot.action==='template-switch'?`已切换模板，原文件内容保持不变。${saved?'':'本机保存失败，请导出备份。'}`:`${initial?'已创建可编辑的模板草稿，创作要求已放入内容，其他章节可继续补充。':'已将本轮修改要求记录到文件中。'}${saved?'':'本机保存失败，请导出备份。'}`,snapshot:next,data:next};
};
export default {Result,placeholder:'补充需要记录到文稿、演示或表格中的内容…',execute} satisfies ConversationRuntime;
