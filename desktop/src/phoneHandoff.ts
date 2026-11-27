import type {Message,Role} from './model.ts';
import type {StageRoute} from './linearStage.ts';

export const phoneHandoffGuidance='手机记录是双方当时说过的话。按时间理解约定和后来的更改；提议要看对方有没有答应，取消后不继续赴旧约。答应出发和实际到场是两件事。只让收信人知道私聊内容，现场人物按当时所见接话。';
const planWords=/改到|改在|改约|换到|换个地方|改成|推迟|提前到|延期|取消|不去了|不用来了|约好|约在|碰头|会合|汇合|见面|等你|等您|到门口|到了|带过来|带过去|说定|instead|reschedul|cancel|meet/i;
const task=/^(?:assistant-operation|dependent-workflow:|computer-workflow:|mobile-tool:|research-chat:|mobile-discovery:|assistant-task:|file-result:)/;
export type PhoneHandoff={rows:Message[];stamp:string;hasPlans?:boolean};
export function phoneHandoff(room:Role,enabled:boolean,history=room.messages):PhoneHandoff {
  if(!enabled)return {rows:[],stamp:'off'};
  const excluded=new Set(history.filter(m=>m.syncDetails?.taskPending || task.test(String(m.syncDetails?.detail??'')) || m.text.startsWith('【任务回执 · ')).flatMap(m=>[m.id,m.replyTo]));
  const byTime=(a:Message,b:Message)=>a.at-b.at || (a.id<b.id?-1:a.id>b.id?1:0);
  const phone=history.filter(m=>m.mode==='dialogue' && !m.revoked && !m.failed && !excluded.has(m.id) &&
    (!m.syncDetails?.status || ['complete','proactive','scene-phone'].includes(String(m.syncDetails.status))) &&
    !m.syncDetails?.stickerId && m.text.trim() && !['[图片]','[表情]'].includes(m.text)).sort(byTime);
  const keep=new Map(phone.slice(-4).map(m=>[m.id,m]));
  const start=Math.max(0,phone.length-80);
  const plans=phone.slice(start).map((m,offset)=>({m,i:start+offset})).filter(({m})=>planWords.test(m.text)).slice(-2);
  const bookmarks:{m:Message;i:number}[]=[];
  for(let i=phone.length-1;i>=0 && bookmarks.length<2;i--)if(phone[i]!.favorite)bookmarks.push({m:phone[i]!,i});
  for(const {m,i} of [...plans,...bookmarks]){
    keep.set(m.id,m);
    const response=phone[i+1];
    if(response && response.mine!==m.mine && (response.replyTo===m.id || !response.replyTo && response.at-m.at<=30*60_000))keep.set(response.id,response);
  }
  const rows=[...keep.values()].sort(byTime);
  const source=rows.map(m=>[m.id,m.at,m.mine?1:0,m.text].join('|')).join('\n');
  let hash=0;
  for(let i=0;i<source.length;i++)hash=(Math.imul(hash,31)+source.charCodeAt(i))|0;
  return {rows,stamp:'p'+(hash>>>0).toString(16)};
}
export function stalePhoneRoute(route:StageRoute|undefined,phone:PhoneHandoff,shownAt:number){
  return !!route && (route.phoneStamp!==undefined?route.phoneStamp!==phone.stamp:phone.hasPlans===true||phone.rows.some(m=>m.at>shownAt));
}
