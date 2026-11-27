import type {Role,Message} from './model.ts';
import type {StageFrame} from './storyStage.ts';
import {stageQuotePrefix} from './stageArchive.ts';

export type StageAppearance={roomId:string;room:string;message:Message;frame:StageFrame;answer:string};

export function stageAppearances(rooms:Role[],actor:Role):StageAppearance[]{
  if(actor.kind!=='role' || actor.freeWorld)return [];
  const delivered=(m:Message)=>!m.failed && !m.revoked && !m.syncDetails?.taskPending && (!m.syncDetails?.status || m.syncDetails.status==='complete');
  const uniqueName=rooms.filter(r=>r.world===actor.world && r.kind==='role' && !r.freeWorld && r.name===actor.name).length===1;
  function spoke(message:Message){
    const speakerId=message.syncDetails?.speakerId;
    if(speakerId)return speakerId===actor.id;
    return uniqueName && message.stage?.speaker===actor.name && (!message.speaker || message.speaker===actor.name);
  }
  const result:StageAppearance[]=[];
  for(const room of rooms){
    if(room.id===actor.id || room.world!==actor.world || room.kind!=='role' || room.freeWorld)continue;
    const spoken=room.messages.filter(m=>m.stage && !m.mine && m.mode==='story' && delivered(m) && spoke(m));
    if(!spoken.length)continue;
    const links=new Set(spoken.map(m=>m.replyTo).filter(Boolean));
    const answers=new Map(links.size?room.messages.filter(m=>links.has(m.id) && m.mine && m.mode==='story' && delivered(m)).map(m=>[m.id,m]):[]);
    for(const message of spoken){
      const frame=message.stage!;
      if(!frame.line.trim() || !message.text.includes(frame.line) || (frame.onStage && !frame.onStage.includes(frame.speaker)))continue;
      const prior=message.replyTo?answers.get(message.replyTo):undefined;
      result.push({roomId:room.id,room:room.name,message,frame,answer:prior && prior.at<=message.at?prior.text:''});
    }
  }
  return result.sort((a,b)=>b.message.at-a.message.at);
}

export function appearanceExcerpt(row:StageAppearance){
  return '在'+row.frame.place+'，'+(row.answer?'老师：「'+stageQuotePrefix(row.answer,120)+'」；':'')+
    row.frame.speaker+'：「'+stageQuotePrefix(row.frame.line,180)+'」';
}

export function guestStageReference(rooms:Role[],actor:Role,query:string){
  const lower=query.slice(-1200).toLowerCase();
  const words=new Set((lower.match(/[\p{Script=Han}]+|[a-z\d]{2,}/gu)??[]).flatMap(w=>
    /[\p{Script=Han}]/u.test(w)?Array.from(w.slice(1),(_,i)=>w.slice(i,i+2)):[w]));
  for(const term of ['老师','用户','我们','什么','这个','你们'])words.delete(term);
  const asks=/记得.{0,8}(哪些|什么)|说过什么|回顾.{0,6}(经历|记忆)/u.test(lower.slice(lower.lastIndexOf('\n')+1));
  const rows=stageAppearances(rooms,actor).map(row=>{
    const text=appearanceExcerpt(row), match=(row.answer+row.frame.line+row.frame.place).toLowerCase();
    const weight=[...words].filter(w=>match.includes(w)).length+(lower.includes(row.frame.place.toLowerCase())?5:0);
    return {row,text,weight};
  }).filter(r=>r.weight>0 || asks).sort((a,b)=>b.weight-a.weight || b.row.message.at-a.row.message.at).slice(0,2);
  return rows.length?'曾在其他会话亲口说过的台词：\n'+rows.map(r=>r.text).join('\n'):'';
}
