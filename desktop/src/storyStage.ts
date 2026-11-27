import type {Message,Role,Workspace} from './model.ts';
import {strictWorld} from './strictStory.ts';

export type StageEvent={kind:'meeting'|'departure'|'promise'|'relationship'|'fact';quote:string;target:string;label:string};
export function readEvent(input:unknown,narration:string,line:string):StageEvent|undefined {
  if(!input||typeof input!=='object')return;
  const e=input as Partial<StageEvent>,q=e.quote;
  if(!e.kind||!['meeting','departure','promise','relationship','fact'].includes(e.kind)||typeof q!=='string'||q.length<2||q.length>200||!(narration.includes(q)||line.includes(q)))return;
  return {kind:e.kind,quote:q,target:String(e.target??'').slice(0,120),label:String(e.label??'').slice(0,40)};
}
export type StageFrame = {
  event?:StageEvent; motion?:string; transition?:string;
  v:1; place:string; onStage?:string[]; backdrop:'cafe'|'library'|'studio'; speaker:string;
  linear?:true; mood:'calm'|'bright'|'thoughtful'|'surprised'; narration:string; line:string; choices:string[];
};
export function readStage(value:unknown):StageFrame|undefined {
  if(!value || typeof value!=='object' || Array.isArray(value)) return;
  const row=value as Record<string,unknown>;
  const field=(v:unknown,n:number)=> typeof v==='string' && v.trim().length>0 && v.trim().length<=n ? v.trim() : '';
  const place=field(row.place,60),speaker=field(row.speaker,120),line=field(row.line,320),narration=field(row.narration,320);
  const choices=Array.isArray(row.choices)?row.choices.map(c=>field(c,120)):[];
  if(row.v!==1 || !place || !speaker || !line || (!narration && !(row.linear===true && (row.narration==='' || row.narration===undefined))) || !Array.isArray(row.choices) || (choices.length!==2 && !(row.linear===true && choices.length===0)) ||
    (choices.length===2 && (!choices[0] || !choices[1] || choices[0]===choices[1])) ||
    (row.backdrop!=='cafe' && row.backdrop!=='library' && row.backdrop!=='studio') ||
    !['calm','bright','thoughtful','surprised'].includes(String(row.mood)))return;
  const onStage=row.onStage;
  if(onStage!==undefined && (!Array.isArray(onStage) || onStage.length<1 || onStage.length>3 ||
    !onStage.every(n=>field(n,120)===n && !!n) || new Set(onStage).size!==onStage.length || !onStage.includes(speaker)))return;
  const event=readEvent(row.event,narration,line);
  return {v:1,place,speaker,line,narration,
    ...(['left','right','hop','nod'].includes(String(row.motion))?{motion:String(row.motion)}:{}),
    ...(['cut','fade'].includes(String(row.transition))?{transition:String(row.transition)}:{}),...(event?{event}:{}),...(row.linear===true?{linear:true as const}:{}),...(onStage?{onStage:onStage as string[]}:{}),choices,backdrop:row.backdrop,mood:row.mood as StageFrame['mood']};
}
export function stageJsonText(raw:string):string {
  const text=raw.trim();
  if(/^[{\[]/.test(text)||!text.includes('```'))return text;
  if(text.length>=6 && text.startsWith('```') && text.endsWith('```') && !text.includes('\n')){
    const inner=text.slice(3,-3).trimStart().replace(/^json/,'').trim();
    if(/^[{\[]/.test(inner))return inner;
  }
  const lines=text.split(/\r\n?|\n/);
  const marks=lines.flatMap((line,i)=>line.trimStart().startsWith('```')?[i]:[]);
  if(marks.length!==2)return text;
  const open=marks[0]!,close=marks[1]!;
  if(!/^```(?:json|application\/json)?$/i.test(lines[open]!.trim())||lines[close]!.trim()!=='```')return text;
  if([...lines.slice(0,open),...lines.slice(close+1)].some(line=>/[{\[]/.test(line)))return text;
  return lines.slice(open+1,close).join('\n').trim();
}
export class StageFrameFormatError extends Error {}
export function decodeStage(raw:string,names:string[],strictPlace?:string):StageFrame {
  let input;
  try{input=JSON.parse(stageJsonText(raw));}catch{throw new StageFrameFormatError('本幕 JSON 不完整或无法解析。');}
  if(!input || !Array.isArray(input.choices) || input.choices.length!==2 || input.choices[0]===input.choices[1])
    throw new StageFrameFormatError('本幕需要两句不同的老师台词（choices）。');
  const frame=readStage({v:1,backdrop:'studio',mood:'calm',...input});
  if(!frame||frame.linear)throw new StageFrameFormatError('请检查本幕的地点、说话者、在场名单、旁白、台词和镜头字段。');
  if((frame.onStage??[frame.speaker]).some(name=>!names.includes(name)))
    throw new StageFrameFormatError('本幕有人不在可出场角色名单中。speaker 和 onStage 请使用 cast 中的原名。');
  return validateStage(frame,names,strictPlace);
}
export function validateStage(frame:StageFrame,names:string[],strictPlace?:string){
  const missing=(frame.onStage??[frame.speaker]).find(n=>!names.includes(n));
  if(missing)throw Error('「'+missing+'」不在本段可出场角色名单中，请核对角色或确认入场。');
  if(strictPlace && frame.place!==strictPlace)throw Error('本幕地点与严格世界线不同，请先确认转场。');
  return frame;
}
export function stageCast(work:Workspace,focus:Role,hint='') {
  const world=work.worlds.find(w=>w.id===focus.world);
  return work.conversations.filter(r=>r.world===focus.world && r.kind==='role' &&
      (!r.temporary || r.id===focus.id) && (focus.temporary || !strictWorld(world)||world?.scene?.cast.includes(r.id)))
    .sort((a,b)=>Number(b.id===focus.id)-Number(a.id===focus.id) || Number(hint.includes(b.name))-Number(hint.includes(a.name)))
    .filter((r,i,all)=>all.findIndex(o=>o.name===r.name)===i).slice(0,60);
}
export type KnownStageFact={room:Role;message:Message;label:string;fact:string;quote:string};
export function knownStageFacts(rooms:Role[],role:Role):KnownStageFact[]{
  const audience=role.freeWorld?(role.presentActors??role.members):role.kind==='role'?[role.id]:role.members;
  if(!audience.length)return [];
  const facts:KnownStageFact[]=[];
  for(const room of rooms){
    if(room.world!==role.world || (room.temporary || role.temporary) && room.id!==role.id)continue;
    for(const message of room.messages){
      const frame=message.stage;
      if(!frame || message.mode!=='story' || message.mine || message.revoked || message.failed || message.syncDetails?.taskPending)continue;
      const record=message.syncDetails?.storyRecord as {state?:string;fact?:string;evidence?:string;witnesses?:unknown[];informed?:unknown[]}|undefined;
      if(record?.state!=='confirmed' || typeof record.fact!=='string' || !record.fact.trim() ||
          typeof record.evidence!=='string' || !record.evidence || !message.text.includes(record.evidence) ||
          !(frame.line.includes(record.evidence)||frame.narration.includes(record.evidence)) || !Array.isArray(record.witnesses))continue;
      const witnesses=record.witnesses, informed=Array.isArray(record.informed)?record.informed:[];
      if(audience.every(id=>witnesses.includes(id)||informed.includes(id))){
        facts.push({room,message,label:audience.every(id=>witnesses.includes(id))?'亲历':'事后获知',fact:record.fact,quote:record.evidence});
      }
    }
  }
  return facts.sort((a,b)=>a.message.at-b.message.at);
}
export function stageFactReference(work:Workspace,role:Role,cast?:string[]){
  const facts=knownStageFacts(work.conversations,role).filter(f=>{
    if(!cast)return true;
    const record=f.message.syncDetails?.storyRecord as {witnesses:string[];informed?:string[]};
    return cast.length>0 && cast.every(id=>record.witnesses.includes(id)||record.informed?.includes(id));
  }).slice(-8);
  return facts.length?'已确认的演出经历：\n'+facts.map(f=>f.label+' · '+f.fact.slice(0,300)).join('\n'):'';
}
export function stageBody(frame:StageFrame) {return (frame.narration?frame.narration+'\n\n':'')+frame.speaker+'：「'+frame.line+'」';}
export function lastStory(messages:Message[]) {const rows=messages.filter(m=>m.mode==='story'&&!m.revoked&&!m.failed);return rows[rows.length-1];}

