import type { Role } from './model';

// The service's list response also contains runtime status. Only republish editable settings.
export function qqSavedOptions(route:Record<string,unknown>){
  const keys=['mediaEnabled','generationRetries','faceSending','stickerSending','expressionEvery','stickerCollect',
    'stickerVisualCollect','proactive','turns','memory','context','reminders','events','pythonWorkshop','pythonRepair','replyBackend'];
  return Object.fromEntries(keys.filter(key=>route[key]!==undefined).map(key=>[key,route[key]]));
}

export async function newQqRoute(role:Role, kind:'private'|'group', peer:string, users:string, limit:number) {
  const valid = /^[1-9][0-9]{4,14}$/;
  const allowed=kind==='private'?[peer]:[...new Set(users.trim().split(/[，,;；\s]+/))];
  if(!valid.test(peer) || allowed.length>20 || !allowed.every(id=>valid.test(id))) throw new Error('请填写有效的 QQ 号、群号和允许回应的成员。');
  if(!Number.isInteger(limit)||limit<1||limit>200) throw new Error('每日额度须为 1–200。');
  const bytes=new TextEncoder().encode('kivotos-knowledge-v1'+'1:0'+'4:2400');
  const revision=Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',bytes)),v=>v.toString(16).padStart(2,'0')).join('');
  return {id:crypto.randomUUID(),roleId:role.id,peer,kind,enabled:true,allowedUsers:allowed,dailyLimit:limit,expectedRevision:0,
    includeReferences:false,profile:{name:role.name,persona:role.persona,rolePreferences:{},memories:'',
      worldBook:{enabled:true,budget:2400,scanMessages:4,entries:[]},knowledgeContext:{enabled:false,budget:2400,documents:[],revision}}};
}
