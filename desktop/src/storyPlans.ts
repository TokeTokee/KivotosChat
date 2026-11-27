import {phoneHandoff} from './phoneHandoff.ts';
import type {Message,Role} from './model.ts';
import {memorySourceVersion,usableMemorySource} from './memoryRecall.ts';

export const planLabels={proposed:'提议',agreed:'已约定',changed:'已改期或改约',cancelled:'已取消',done:'已履约'} as const;
export type PlanState=keyof typeof planLabels;
export type PlanMark={thread:string;title:string;state:PlanState;quote:string;version:string;told:string[];derived?:boolean};
export type PlanStep={mark:PlanMark;room:Role;message:Message;audience:Set<string>;automatic:boolean};
export type PlanTrack={id:string;steps:PlanStep[];last:PlanStep};
const idOK=(v:unknown):v is string=>typeof v==='string' && /^[A-Za-z0-9_-]{1,100}$/.test(v);
export function readPlanMark(value:unknown):PlanMark|undefined{
  if(!value || typeof value!=='object')return;
  const m=value as Partial<PlanMark>;
  if(!idOK(m.thread)||typeof m.title!=='string'||!m.title.trim()||m.title.length>60||typeof m.state!=='string'||!Object.prototype.hasOwnProperty.call(planLabels,m.state)||
     typeof m.quote!=='string'||!m.quote.trim()||m.quote.length>200||typeof m.version!=='string'||!/^[a-z0-9]+-[0-9a-f]{1,8}$/.test(m.version)||
     !Array.isArray(m.told)||m.told.length>100||!m.told.every(idOK))return;
  return m as PlanMark;
}
export function canMarkPlan(room:Role,m:Message){return room.kind==='role'&&!room.freeWorld && usableMemorySource(m) && !!m.text.trim() && !['[图片]','[表情]'].includes(m.text.trim());}
function planRecord(m:Message){
  const r=m.syncDetails?.storyRecord as {state?:string;witnesses?:unknown[];informed?:unknown[];evidence?:string;fact?:string}|undefined;
  if(!m.stage||r?.state!=='confirmed'||typeof r.evidence!=='string'||!r.evidence.trim()||!m.text.includes(r.evidence)||
     !(m.stage.line.includes(r.evidence)||m.stage.narration.includes(r.evidence)))return;
  return r;
}
function automaticMark(m:Message):PlanMark|undefined{
  const e=m.stage?.event,r=planRecord(m);
  if(e?.kind!=='promise'||!r||r.evidence!==e.quote||!r.fact||e.quote.length>200)return;
  return {thread:'e-'+m.id,title:e.quote.slice(0,60),state:'agreed',quote:e.quote,version:memorySourceVersion(m.text),told:[]};
}
export function planStep(room:Role,m:Message):PlanStep|undefined{
  if((!m.syncDetails?.planMark && !m.stage?.event)||!canMarkPlan(room,m))return;
  const manual=readPlanMark(m.syncDetails?.planMark);
  const event=manual?.derived?automaticMark(m):undefined;
  const mark=manual?.derived?(event?{...event,thread:manual.thread}:undefined):manual??automaticMark(m);
  if(!mark || mark.version!==memorySourceVersion(m.text)||!m.text.includes(mark.quote))return;
  const r=planRecord(m);
  const audience=new Set(m.stage
    ?[...(Array.isArray(r?.witnesses)?r.witnesses:[]),...(Array.isArray(r?.informed)?r.informed:[]),m.syncDetails?.speakerId].filter(idOK)
    :[room.id]);
  mark.told.forEach(id=>audience.add(id));
  return {mark,room,message:m,audience,automatic:!manual||manual.derived===true};
}
const planDate=new Intl.DateTimeFormat('sv-SE',{year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',timeZoneName:'shortOffset'});
function replyState(text:string):PlanState|undefined{
  const s=text.trim();
  if(!s || s.length>200 || /[？?「」“”吗嗎¿]|[呢么麼][。！! ]*$|如果|也许|假如|要不要|要是|能不能|怎么样|好吗|行吗|能否|不一定|还没|并未|没有取消|没取消|别取消|不取消|不用改|不改|可能|考虑|取消不了|没改/u.test(s))return;
  if(/(?:取消(?:这次|了|约定|见面|行程)|^(?:那就)?取消[。！!，, ]*$|(?:今天|这次|这回|那我|我)(?:就)?不去(?:了|啦)|不用再?等我)/u.test(s))return 'cancelled';
  if(/(?:改到|改在|改为|改成|推迟到|提前到|换到|延期到).+/u.test(s))return 'changed';
  if(/说好的.{0,28}(?:已经|都).{0,12}(?:完成|办好|还好|交好)|(?:按约|如约)(?:完成|交付|归还)|(?:这件事|这次约定|约好的事)(?:已经|都)?(?:完成|办好)了/u.test(s))return 'done';
  if(/^(?:好[的呀啊哇哦]?|可以[呀啊]?|没问题|一言为定|说定了|就这么定了|那就说定了)(?:$|[，,。！!～~\s])/u.test(s))return 'agreed';
}
function roomSteps(room:Role):PlanStep[]{
  const known=new Map<string,PlanStep>();
  for(const m of room.messages){
    if(!m.syncDetails?.planMark && !m.stage?.event)continue;
    const step=planStep(room,m);if(step)known.set(m.id,step);
  }
  if(!known.size)return [];
  const automaticReplies=new Set<string>();
  const children=new Map<string,Message[]>();
  for(const m of room.messages){
    if(m.mode!=='dialogue'||!m.replyTo||m.syncDetails?.planMark||!canMarkPlan(room,m)||!replyState(m.text))continue;
    const list=children.get(m.replyTo)??[];list.push(m);children.set(m.replyTo,list);
  }
  const queue=[...known.values()];
  for(let i=0;i<queue.length;i++){
    const parent=queue[i]!;
    if(parent.message.mode!=='dialogue'||!parent.audience.has(room.id)||['done','cancelled'].includes(parent.mark.state))continue;
    for(const m of children.get(parent.message.id)??[]){
      const state=replyState(m.text)!;
      if(known.has(m.id) || m.at<parent.message.at || state==='agreed' && (parent.message.mine===m.mine||parent.mark.state!=='proposed'))continue;
      const mark={...parent.mark,state,quote:m.text.trim(),version:memorySourceVersion(m.text),told:[]};
      const step={mark,room,message:m,audience:new Set([room.id]),automatic:true};
      known.set(m.id,step);queue.push(step);automaticReplies.add(m.id);
    }
  }
  const latest=new Map<string,PlanStep>(),shown=new Set<string>();
  return [...known.values()].sort((a,b)=>a.message.at-b.message.at).filter(step=>{
    const last=latest.get(step.mark.thread);
    if(automaticReplies.has(step.message.id) && (!shown.has(step.message.replyTo!) || last &&
       (['done','cancelled'].includes(last.mark.state)||step.mark.state==='agreed' && last.message.id!==step.message.replyTo)))return false;
    shown.add(step.message.id);latest.set(step.mark.thread,step);return true;
  });
}
export function planTracks(rooms:readonly Role[],world:string,audience:readonly string[]|undefined,phone=true):PlanTrack[]{
  const groups=new Map<string,PlanStep[]>();
  for(const room of rooms){
    if(room.world!==world||room.kind!=='role'||room.freeWorld)continue;
    for(const step of roomSteps(room)){
      if(!phone&&step.message.mode==='dialogue' || audience && (!audience.length||!audience.every(id=>step.audience.has(id))))continue;
      const steps=groups.get(step.mark.thread)??[];
      steps.push(step);groups.set(step.mark.thread,steps);
    }
  }
  return Array.from(groups,([id,steps])=>{
    steps.sort((a,b)=>a.message.at-b.message.at||a.message.id.localeCompare(b.message.id));
    return {id,steps,last:steps[steps.length-1]!};
  }).sort((a,b)=>b.last.message.at-a.last.message.at||a.id.localeCompare(b.id));
}
export function planAudience(room:Role){return room.freeWorld?(room.presentActors??room.members):room.kind==='role'?[room.id]:room.members;}
export function planReference(rooms:readonly Role[],room:Role,phone:boolean,audience=planAudience(room),query=""){
  const tracks=planTracks(room.temporary?[room]:rooms.filter(r=>!r.temporary),room.world,audience,phone);
  if(!tracks.length)return '';
  const names=audience.map(id=>rooms.find(r=>r.world===room.world&&r.id===id)?.name).filter(Boolean).join('、');
  const score=(t:PlanTrack)=>Number(query.includes(t.last.mark.title))*4+Number(!['done','cancelled'].includes(t.last.mark.state));
  return '约定进展（'+names+'已知，其他角色按各自见闻行动）。时间是原消息的当地发送时间。提议仍待答复，改约以最新记录为准，已取消或履约的事不要再次赴约。\n'+tracks.sort((a,b)=>score(b)-score(a)).slice(0,6).map(({last:{mark,message},steps})=>{
    const previous=steps.length>1?steps[steps.length-2]!.mark:undefined;
    return planDate.format(message.at)+' · '+mark.title+' · '+(previous?'先前「'+previous.quote.slice(0,80)+'」 → ':'')+planLabels[mark.state]+' · '+mark.quote.slice(0,140);
  }).join('\n');
}
export function savePlanMark(room:Role,message:Message,mark:PlanMark|undefined,expected:string,previous:unknown){
  if(!canMarkPlan(room,message)||memorySourceVersion(message.text)!==expected||
     JSON.stringify(message.syncDetails?.planMark??null)!==JSON.stringify(previous??null))throw Error('原消息或约定已改变，请重新打开。');
  if(mark && (!readPlanMark(mark)||mark.version!==expected||!message.text.includes(mark.quote)))throw Error('请填写约定名称，并保留消息中连续的一段原话。');
  const details={...message.syncDetails};if(mark)details.planMark=mark;else delete details.planMark;
  message.syncDetails=details;
}

export function stagePlanAudience(rooms:readonly Role[],room:Role,names?:readonly string[]){
  const ids=new Set([room.id]);
  for(const name of names??[]){
    const candidates=rooms.filter(r=>r.world===room.world && r.kind==='role' && (!r.temporary||r.id===room.id) && r.name===name);
    if(candidates.length!==1)return [];
    ids.add(candidates[0]!.id);
  }
  return [...ids];
}
export function storyHandoff(room:Role,enabled:boolean,rooms:readonly Role[]){
  const phone=phoneHandoff(room,enabled);
  const tracks=planTracks(room.temporary?[room]:rooms.filter(r=>!r.temporary),room.world,[room.id],enabled);
  if(!tracks.length)return phone;
  const inputs=tracks.map(t=>t.steps.map(({mark,audience,message})=>[mark.thread,mark.title,mark.state,mark.quote,message.at,[...audience].sort()]));
  return {...phone,hasPlans:true,stamp:'p'+memorySourceVersion(phone.stamp+JSON.stringify(inputs)).split('-')[1]};
}
