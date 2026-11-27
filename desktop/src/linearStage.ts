import {chapterRanges,StageScriptFormatError,type ReadingLevel} from './stageReading.ts';
import {readStage,stageJsonText,type StageFrame} from './storyStage.ts';
export type StageStyle='step'|'linear'|'short';
export type StageAction='write'|'quickStart'|'next'|'choice'|'auto'|'prefetch'|'retryPrefetch'|'release';
export type StageBufferInfo={label:string;issue?:string;ready?:boolean;timing?:string};
export type StageBeat={frame:StageFrame;reactions:string[];reactionSpeakers?:string[];heardBy?:string[]};
export type StageRoute={anchor:string;batch?:string;phoneStamp?:string;short?:boolean;direction?:string;total:number;reactions:string[];reactionSpeakers?:string[];remaining:StageBeat[]};

function reactions(value:unknown):string[]|undefined {
  if(!Array.isArray(value) || (value.length!==0 && value.length!==2))return;
  if(!value.every(t=>typeof t==='string' && t.trim().length>0 && t.trim().length<=320))return;
  const lines=value.map(t=>t.trim());
  if(new Set(lines).size===lines.length)return lines;
}
function reactionSpeakers(value:unknown):string[]|undefined{
  return Array.isArray(value) && value.length===2 && value.every(n=>typeof n==='string' && n.trim() && n.length<=120)?value:undefined;
}
function readBeat(input:unknown):StageBeat|undefined {
  if(!input || typeof input!=='object')return;
  const item=input as Record<string,unknown>;
  const frame=readStage({...item,linear:true});
  const replies=reactions(item.reactions??[]);
  if(frame && replies && replies.length===frame.choices.length){
    const names=item.heardBy;
    const heardBy=frame.event && Array.isArray(names) && names.length<=3 && names.includes(frame.speaker) && names.every(n=>typeof n==='string' && n.length>0 && n.length<=120)?names as string[]:undefined;
    return {frame,reactions:replies,...(reactionSpeakers(item.reactionSpeakers)?{reactionSpeakers:item.reactionSpeakers as string[]}:{}),...(heardBy?{heardBy}:{})};
  }
}
export function routeWire(route:StageRoute|undefined){
  return route?{...route,remaining:route.remaining.map(b=>({...b.frame,...(b.reactionSpeakers?{reactionSpeakers:b.reactionSpeakers}:{}),...(b.heardBy?{heardBy:b.heardBy}:{}),reactions:b.reactions}))}:null;
}
export function readRoute(value:unknown):StageRoute|undefined {
  if(!value || typeof value!=='object')return;
  const r=value as Record<string,unknown>,total=r.total;
  if(typeof r.anchor!=='string'||!/^[\w-]{1,80}$/.test(r.anchor)||typeof total!=='number'||!Number.isInteger(total)||
     total<3||total>60||!Array.isArray(r.remaining)||r.remaining.length>=total)return;
  const replies=reactions(r.reactions);
  if(!replies || (!r.remaining.length && replies.length))return;
  const tail=r.remaining.map(b=>b && typeof b==='object' && b.frame ? readBeat({...b.frame,...(b.reactionSpeakers?{reactionSpeakers:b.reactionSpeakers}:{}),...(b.heardBy?{heardBy:b.heardBy}:{}),reactions:b.reactions}):readBeat(b));
  if(tail.some(b=>!b))return;
  return {anchor:r.anchor,...(reactionSpeakers(r.reactionSpeakers)?{reactionSpeakers:r.reactionSpeakers as string[]}:{}),...(typeof r.phoneStamp==='string' && /^(?:off|p[0-9a-f]{1,8})$/.test(r.phoneStamp)?{phoneStamp:r.phoneStamp}:{}),...(r.short===true?{short:true,...(typeof r.direction==='string'&&r.direction?{direction:r.direction.slice(0,1000)}:{})}:{}),...(typeof r.batch==='string'&&/^[\w-]{1,80}$/.test(r.batch)?{batch:r.batch}:{}),total,reactions:replies,remaining:tail as StageBeat[]};
}
export function readChapter(raw:string,length?:ReadingLevel,cast:readonly string[]=[],playerNames:readonly string[]=[],maxLines?:number):StageBeat[] {
  let rows:unknown,scene:Record<string,unknown>={};
  const text=stageJsonText(raw);
  try{const doc=JSON.parse(text);rows=doc?.beats;scene=doc?.scene??{};}
  catch{if(text.startsWith('{'))throw new StageScriptFormatError();}
  if(!Array.isArray(rows))throw Error('线性剧情回复需要完整的 beats 数组。');
  try{return playableChapter(rows,scene,length,cast,playerNames,maxLines);}
  catch(error){throw new StageScriptFormatError(error instanceof Error?error.message:'剧本字段无效。');}
}

function playableChapter(rows:unknown[],scene:Record<string,unknown>,length:ReadingLevel|undefined,
    cast:readonly string[],playerNames:readonly string[],maxLines?:number):StageBeat[]{
  if(rows.length<3||rows.length>122)throw Error('本段拍数超出范围。');
  // Preserve standalone stage directions on the next playable beat.
  const spoken:Record<string,any>[]=[];
  let directions:string[]=[],changes:Record<string,unknown>={};
  for(const [index,entry] of rows.entries()){
    if(Array.isArray(entry) && (entry.length!==2 || !entry.every(v=>typeof v==='string' && v.trim())))
      throw Error('第 '+(index+1)+' 拍的简写需要角色名和台词。');
    if(!entry || typeof entry!=='object')throw Error('剧本中有一拍缺少台词。');
    const row:Record<string,unknown>=Array.isArray(entry)?{speaker:entry[0],line:entry[1]}:entry as Record<string,unknown>;
    const narrator=!row.speaker || ['旁白','narrator'].includes(String(row.speaker).trim().toLowerCase()) && !cast.includes(String(row.speaker));
    if(narrator && (row.choices==null || (Array.isArray(row.choices) && !row.choices.length))
        && (row.reactions==null || (Array.isArray(row.reactions) && !row.reactions.length))){
      const text=[row.narration,row.line].filter((v):v is string=>typeof v==='string' && !!v.trim());
      if(!text.length)throw Error('独立旁白缺少正文。');
      directions.push(...text);
      for(const k of ['place','backdrop','onStage'])if(row[k]!=null)changes[k]=row[k];
      continue;
    }
    const beat={...changes,...row};
    if(directions.length)beat.narration=[...directions,beat.narration].filter(Boolean).join('\n');
    spoken.push(beat);directions=[];changes={};
  }
  if(directions.length)throw Error('末尾旁白缺少承接台词。');
  if(spoken.length>61)throw Error('本段拍数超出范围。');
  const aliases=new Set([...playerNames,'老师','我','用户','Sensei'].map(n=>n.trim().toLowerCase()).filter(Boolean));
  const player=(name:string)=>!cast.includes(name)&&aliases.has(name.toLowerCase());
  const beats:StageBeat[]=[];
  let checkpoint=false;
  for(const [i,row] of spoken.entries()){
    const tag='第 '+(i+1)+' 拍';
    if(row && typeof row==='object'){
      const inherited=row.onStage==null;
      for(const key of ['place','backdrop','onStage'] as const){
        if(row[key]==null)row[key]=scene[key];else scene[key]=row[key];
      }
      if(inherited && Array.isArray(row.onStage) && cast.includes(row.speaker) && !row.onStage.includes(row.speaker)){
        row.onStage=row.onStage.length<3?[...row.onStage,row.speaker]:[row.speaker];scene.onStage=row.onStage;
      }
      row.v??=1;row.choices??=[];row.narration??='';
      if(!['calm','thoughtful','bright','surprised'].includes(row.mood))row.mood='calm';
      if(!['cafe','studio','library'].includes(row.backdrop))row.backdrop='studio';
    }
    if(!row||typeof row!=='object'||!Array.isArray(row.choices))throw Error(tag+' 缺少台词对象或 choices 数组。');
    const speaker=typeof row.speaker==='string'?row.speaker.trim():'';
    if(row.choices[0] && typeof row.choices[0]==='object'){
      const lines:string[]=[],answers:string[]=[];
      if(row.choices.length!==2)throw Error(tag+' 需要两个可选回答。');
      for(const option of row.choices){
        if(typeof option?.line!=='string'||!Array.isArray(option.reactions)||option.reactions.length!==1||typeof option.reactions[0]!=='string')
          throw Error(tag+' 每个选项需要一条台词和一句对应回应。');
        lines.push(option.line);answers.push(option.reactions[0]);
      }
      if(row.reactions!==undefined && (!Array.isArray(row.reactions)||(row.reactions.length && JSON.stringify(row.reactions)!==JSON.stringify(answers))))
        throw Error(tag+' 有两组不一致的选项回应。');
      row.choices=lines;row.reactions=answers;
    }
    if(Array.isArray(row.onStage)){
      row.onStage=row.onStage.map((n:unknown)=>{
        if(typeof n!=='string')throw Error(tag+' 的出场名单包含无效名字。');
        return n.trim();
      }).filter((n:string)=>!player(n));
    }
    if(row.choices.length){
      if(checkpoint||i+1>=spoken.length)throw Error(tag+' 的选项需要唯一，且后面要有角色接话。');
      checkpoint=true;
      const next=typeof spoken[i+1]?.speaker==='string'?spoken[i+1]!.speaker.trim():'';
      if(row.choices.length!==2||!Array.isArray(row.reactions)||row.reactions.length!==2||!next||player(next))
        throw Error(tag+' 需要两个选项、两句回应和下一位发言角色。');
      row.reactions=row.reactions.map((value:unknown)=>{
        if(typeof value!=='string')throw Error(tag+' 的回应需要是文字。');
        const reply=value.trim(),prefix=[next+'：',next+':'].find(p=>reply.startsWith(p));
        return prefix?reply.slice(prefix.length).trim():reply;
      });
    }
    if(player(speaker)){
      const previous=beats[beats.length-1];
      if(row.choices.length!==2||!previous||typeof row.place!=='string'||previous.frame.place!==row.place.trim())
        throw Error(tag+' 把玩家写成了角色；选项应接在同一场景的角色台词后。');
      if(row.onStage!==undefined && !Array.isArray(row.onStage))throw Error(tag+' 出场名单格式有误。');
      for(const name of row.onStage??[])if(cast.length&&!cast.includes(name))throw Error(tag+' 的「'+name+'」不在本段可出场角色名单中。');
      const combined=readBeat({...previous.frame,choices:row.choices,reactions:row.reactions});
      if(!combined)throw Error(tag+' 的两个选项或回应无效。');
      beats[beats.length-1]=combined;
    }else{
      const beat=readBeat(row);
      if(!beat)throw Error(tag+' 的角色、台词、出场名单或选项格式有误。');
      beats.push(beat);
    }
  }
  if(!checkpoint)throw Error('本段没有可供玩家选择的两句回答。');
  const min=3,max=maxLines??(length===undefined?60:chapterRanges[length][1]);
  if(beats.length<min||beats.length>max)throw Error('本段需要 '+min+'～'+max+' 句角色台词，实际有 '+beats.length+' 句。');
  return beats;
}

export function queuedBeats(route:StageRoute|undefined, anchor:string, frame:StageFrame|undefined,action:StageAction,line:string):StageBeat[]|undefined {
  if(action==='write')return;
  if(!route || route.anchor!==anchor || !frame?.linear || route.remaining.length===0){
    if(action==='auto')throw Error('本段的自动阅读已停止。');
    if(action==='choice')throw Error('这个选项已过期，请从当前台词继续。');
    return;
  }
  const [next,...rest]=route.remaining;
  if(!next) return;
  if(action==='next'||action==='auto'){
    if(frame.choices.length)throw Error('请先选择台词，或写下自己的回答。');
    return [next,...rest];
  }
  const i=frame.choices.indexOf(line),reaction=route.reactions[i];
  if(i<0||!reaction)throw Error('这个选项已过期，请从当前台词继续。');
  const updated={...next.frame,line:reaction};
  const speaker=route.short?route.reactionSpeakers?.[i]:undefined;
  if(speaker && speaker!==updated.speaker && updated.onStage?.includes(speaker)){
    const {heardBy:_,...beat}=next;
    delete updated.event;
    updated.speaker=speaker;updated.mood='calm';
    return [{...beat,frame:updated},...rest];
  }
  if(updated.event && !updated.line.includes(updated.event.quote) && !updated.narration.includes(updated.event.quote))delete updated.event;
  return [{...next,frame:updated},...rest];
}
