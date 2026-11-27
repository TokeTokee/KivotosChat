import type {StageFrame} from './storyStage.ts';
import type {StageBeat} from './linearStage.ts';
import {StageScriptFormatError} from './stageReading.ts';

function stageKey(raw:string){
  let key=raw.normalize('NFKC').trim().replace(/^\*+|\*+$/g,'').trim();
  while(key.length>=2 && ['【】','[]','「」','()'].includes(key[0]!+key[key.length-1]!))key=key.slice(1,-1).trim();
  return key;
}
const actingMoods:Record<string,StageFrame['mood']>={平静:'calm',愉快:'bright',高兴:'bright',沉思:'thoughtful',惊讶:'surprised',吃惊:'surprised',微笑:'bright',轻笑:'bright',犹豫:'thoughtful',迟疑:'thoughtful',低声:'calm',轻声:'calm',小声:'calm',calm:'calm',bright:'bright',thoughtful:'thoughtful',surprised:'surprised'};
function castResolver(names:string[]){
  const forms=names.map(name=>{
    const key=stageKey(name).toLowerCase();
    return {name,parts:[key,key.split('(')[0]!.trim(),...Array.from(key.matchAll(/\(([^()]+)\)/g),m=>m[1]!.trim().split(/\s*[/／|｜、]\s*/u)).flat()]};
  });
  function named(label:string){
    const key=stageKey(label).toLowerCase();
    const exact=forms.filter(r=>r.parts.includes(key));
    if(exact.length)return exact.length===1?exact[0]!.name:undefined;
    if(!/^\p{Script=Han}{2,}$/u.test(key))return;
    const matches=forms.filter(r=>r.parts.some(p=>p.endsWith(key)));
    return matches.length===1?matches[0]!.name:undefined;
  }
  return (label:string)=>{
    const key=stageKey(label);
    if(names.includes(key))return key;
    const tag=/^(?:@|#|角色\s*|编号\s*)?0?([1-9]\d?)(?:[\s·\/／:：-]+(.+)|\s*[(【\[](.+?)[)】\]]|(\p{L}.*))?$/u.exec(key);
    if(!tag)return named(key.replace(/^@/,'').trim());
    const name=names[Number(tag[1])-1],suffix=(tag[2]??tag[3]??tag[4]??'').trim();
    return !suffix||named(suffix)===name?name:undefined;
  };
}

export function shortStageModel(fast?:string,main?:string):string {
  return fast?.trim() || (/(?:^|[/_.:-])flash(?:$|[/_.:-])/i.test(main?.trim()??'')?main!.trim():'');
}

export function readShortStage(raw:string,names:string[],confirmed?:string,previous?:StageFrame,opening?:string[],newDirection=false):StageBeat[]{
  let place=confirmed??previous?.place??'当前场景',declaredPlace=false;
  const resolve=castResolver(names);
  let present=opening??(previous?.onStage??[]).filter(name=>names.includes(name));
  let rosterWritten=!!opening,explicit=rosterWritten||(!newDirection&&present.length>0),unknown=0,lastUnknown='',missedAfter=-1;
  const beats:StageBeat[]=[],options:[string,string][]=[],narration:string[]=[];
  let optionAfter:number|undefined;
  for(const rawLine of choiceLines(raw,names)){
    const record=rawLine.trim().replace(/^(?:[-*•]\s+|\d+[.)、]\s*)/,'');
    const bracket=/^(?:【([^】]+)】|\[([^\]\n]+)\])\s*[:：]?\s*(.+)$/.exec(record);
    const line=bracket?(bracket[1]??bracket[2])+'：'+bracket[3]:record;
    const colon=line.search(/[:：]/);
    if(colon<1){
      if(line.length>=8 && line.length<=260 && present.some(name=>line.startsWith(name)))narration.push(line);
      continue;
    }
    const header=stageKey(line.slice(0,colon));
    const aside=/^(.+?)\s*\(([^()]+)\)$/.exec(header);
    const mood=aside && Object.prototype.hasOwnProperty.call(actingMoods,aside[2]!)?actingMoods[aside[2]!]:undefined;
    const key=mood?aside![1]!.trim():header;
    const tail=line.slice(colon+1).trim();
    const value=shortDialogue(line.startsWith('**')&&tail.startsWith('**')?tail.slice(2):tail);
    if(key==='地点'||key==='场景'){
      if(!value)continue;
      if(confirmed && value!==confirmed)throw Error('本段地点与严格世界线不同，请先确认转场。');
      if(value.length>60 || ((beats.length||declaredPlace) && value!==place))
        throw new StageScriptFormatError('短段只使用一个地点。');
      place=value;declaredPlace=true;
      if(previous?.place!==place && !beats.length && !rosterWritten){present=[];explicit=false;}
     }else if(['在场','出场名单','入场','登场','退场','离场'].includes(key)){
      const actors=value.split(/\s*[,，、|｜;；]\s*|\s+(?=[@#＠＃]\s*[0-9０-９])/).map(v=>{
        const name=resolve(v);
        if(!name)throw new StageScriptFormatError('名单中的「'+v.slice(0,36)+'」不明确，请用 @编号。');
        return name;
      });
      const revised=['退场','离场'].includes(key)?present.filter(n=>!actors.includes(n)):
        [...new Set(['入场','登场'].includes(key)?[...present,...actors]:actors)];
      if(revised.length>3)throw new StageScriptFormatError('同一镜头最多三人。');
      if(opening && !beats.length && (opening.length!==revised.length||opening.some(n=>!revised.includes(n))))throw new StageScriptFormatError('开场在场名单需要与老师指定的人物一致。');
      present=revised;explicit=true;rosterWritten=true;
    }else if(key==='事件摘录'){
      const last=beats[beats.length-1],separator=value.search(/[｜|]/);
      const kinds={约定:'promise',会合:'meeting',离场:'departure',经过:'fact'} as const;
      const kind=kinds[value.slice(0,separator).trim() as keyof typeof kinds];
      const quote=value.slice(separator+1).trim();
      if(last && !last.frame.event && separator>0 && kind && quote.length>=2 && quote.length<=200 &&
        (last.frame.line.includes(quote)||last.frame.narration.includes(quote))){
        last.frame={...last.frame,event:{kind,quote,target:'',label:''}};
        last.heardBy=last.frame.onStage?.slice();
      }
    }else if(['旁白','场景描写','动作描写'].includes(key)){
      if(value)narration.push(value);
    }else if(!names.includes(key) && /^(?:(?:选项|选择)\s*[AB一二甲乙12]?|[AB])$/i.test(key)){
      const pair=line.slice(colon+1).split(optionDivider);
      if(pair.length===2){
        if(optionAfter!==beats.length){options.length=0;optionAfter=beats.length;}
        options.push([pair[0]!.trim(),pair[1]!.trim()]);
      }
    }else{
      const name=resolve(key);
      if(!name){unknown++;lastUnknown=key;missedAfter=beats.length;narration.length=0;continue;}
      if(newDirection && !explicit && !beats.length)present=[];
      if(explicit && !present.includes(name))throw new StageScriptFormatError('「'+name+'」已不在场；重新入场前请由留场角色接话。');
      if(!value)continue;
      if(value.length>320)throw new StageScriptFormatError('每行需要一条完整的短台词。');
      if(!present.includes(name))present=[...present,name].slice(-3);
      const backdrop=previous?.place===place?previous.backdrop:place.includes('咖啡')?'cafe':/图书|阅览/.test(place)?'library':'studio';
      const frame:StageFrame={v:1,place,backdrop,speaker:name,mood:mood??'calm',narration:narration.join('\n').slice(0,320),
        line:value,choices:[],onStage:present,linear:true};
      beats.push({frame,reactions:[]});narration.length=0;
      if(beats.length>20)throw new StageScriptFormatError('本段过长，请围绕一个场景写 8～10 句。');
    }
  }
  if(unknown && (beats.length<4 || unknown>1))throw new StageScriptFormatError('未识别发言人「'+lastUnknown.slice(0,40)+'」，请使用名单内的 @编号。');
  // A closing exit can remove listeners from the final shot while its speaker is still talking.
  const last=beats[beats.length-1];
  if(rosterWritten && last && present.includes(last.frame.speaker))last.frame.onStage=present;
  if(missedAfter>=beats.length-1)options.length=0;
  if(beats.length<3)throw new StageScriptFormatError('只收到 '+beats.length+' 句可播放台词，请每行用 @编号：台词。');
  return withShortOptions(beats,options,names,optionAfter);
}

const optionDivider=/\s*(?:[|｜]|→|=>)\s*/;
// Some providers put each reaction on its own line. Only join adjacent, matching branches.
function choiceLines(raw:string,names:string[]){
  const lines=raw.split(/\r\n?|\n/),result:string[]=[];
  const slot=(s:string)=>/[A1一甲]/i.test(s)?1:/[B2二乙]/i.test(s)?2:0;
  const choice=/^\s*(?:[-*•]\s+)?(?:选项|选择)\s*([AB一二甲乙12]?)\s*[:：]\s*(.+)$/i;
  const reply=/^\s*(?:角色)?(?:回应|回复|接话)\s*([AB一二甲乙12]?)\s*[:：]\s*(.+)$/i;
  for(let i=0;i<lines.length;i++){
    const line=lines[i]!,pick=choice.exec(line),next=reply.exec(lines[i+1]??'');
    if(pick && next && !optionDivider.test(pick[2]!) && (!next[1]||slot(next[1])===slot(pick[1]!))
        && !names.includes(line.split(/[:：]/)[0]!.trim()) && !names.includes(lines[i+1]!.split(/[:：]/)[0]!.trim())){
      result.push(line+'｜'+next[2]);i++;
    }else if(!reply.test(line) || names.includes(line.split(/[:：]/)[0]!.trim()))result.push(line);
  }
  return result;
}
function shortDialogue(raw:string){
  let text=raw.trim();
  while(text.length>=2 && ['「」','“”','""'].includes(text[0]!+text[text.length-1]!))text=text.slice(1,-1).trim();
  return text;
}
export function repairShortOptions(beats:StageBeat[],raw:string,names:string[]=[]){
  const options:[string,string][]=[];
  for(const line of choiceLines(raw,[])){
    const match=/^\s*\**\s*((?:选项|选择)\s*[AB一二甲乙12]?|[AB])\s*\**\s*[:：](.*)$/i.exec(line);
    const pair=match?.[2]?.split(optionDivider);
    if(pair?.length===2)options.push([pair[0]!,pair[1]!]);
  }
  return withShortOptions(beats,options,names);
}
function withShortOptions(beats:StageBeat[],rows:[string,string][],names:string[],after?:number){
  const index=after!==undefined && after>0 && after<beats.length?after-1:beats.length-2;
  const next=beats[index+1]?.frame;
  if(!next)return beats;
  const resolve=castResolver(names);
  const options=rows.flatMap(([c,r])=>{
    const choice=shortDialogue(c.replace(/^(?:老师回答|老师)\s*[:：]/,''));
    const raw=shortDialogue(r),prefix=/^([^:：]{1,120})[:：]\s*(.+)$/.exec(raw);
    const actor=prefix?resolve(prefix[1]!):undefined;
    if(prefix && ((!actor && /^[@#]\d/.test(prefix[1]!)) || (actor && !next.onStage?.includes(actor))))return [];
    const reaction=shortDialogue(actor&&prefix?prefix[2]!:raw);
    return choice.length>0 && choice.length<=120 && reaction.length>0 && reaction.length<=320?[{choice,reaction,speaker:actor??next.speaker}]:[];
  });
  const distinctText=(s:string)=>stageKey(s).replace(/[^\p{L}\p{N}]/gu,'').toLowerCase()||s.trim();
  const first=options[0],second=first && options.find(o=>distinctText(o.choice)!==distinctText(first.choice) && distinctText(o.reaction)!==distinctText(first.reaction));
  if(!first || !second)return beats;
  const picks=[first,second],speakers=picks.map(p=>p.speaker);
  return beats.map((b,i)=>i!==index?b:{...b,frame:{...b.frame,choices:picks.map(p=>p.choice)},reactions:picks.map(p=>p.reaction),
    ...(speakers.some(n=>n!==next.speaker)?{reactionSpeakers:speakers}:{})});
}
export function checkShortContinuation(beats:StageBeat[],past:StageFrame[]){
  function key(f:StageFrame){
    const text=f.line.replace(/[^\p{L}\p{N}]/gu,'').toLowerCase();
    return text.length>=4?f.speaker+'\n'+text:undefined;
  }
  const seen=new Set(past.map(key));let run=0,repeats=0;
  for(const {frame} of beats){
    const k=key(frame);
    if(k && seen.has(k)){run++;repeats++;}else run=0;
    if(k)seen.add(k);
    if(run>=2 || (repeats>=3 && repeats*2>=beats.length))
      throw new StageScriptFormatError('本段重复了已写的多句台词。跳过已完成的动作，从结尾之后推进新事件。');
  }
}

export function shortHandoff(past:StageFrame[],future:StageFrame[],redirect:boolean){
  const previous=future[future.length-1]??past[past.length-1];
  if(!previous)return {};
  const recentChoices=[...past.slice(-20),...future].filter(f=>f.choices.length).slice(-2).map(f=>f.choices.map(c=>c.slice(0,64)));
  return {continueFrom:future.length?'待播队列最后一句之后':redirect?'从已播结尾转入老师的新指示':'已播结尾之后',
    lastSpeaker:previous.speaker,lastWords:previous.line.slice(-100),...(recentChoices.length?{recentChoices}:{})};
}

export function shortContinuation(beats:StageBeat[],past:StageFrame[],trimOverlap:boolean){
  const key=(f:StageFrame)=>f.line.replace(/[^\p{L}\p{N}]/gu,'').toLowerCase();
  const limit=trimOverlap?Math.min(beats.length-3,past.length,12):0;
  let overlap=0;
  for(let n=limit;n>0;n--){
    if(beats.slice(0,n).every((b,i)=>{
      const prior=past[past.length-n+i]!;
      const f=b.frame;
      return prior.place===f.place && prior.speaker===f.speaker && key(f).length>=4 && key(prior)===key(f)
        && (!f.narration || f.narration===prior.narration) && (!f.event || f.event.kind===prior.event?.kind && f.event.quote===prior.event?.quote)
        && (!f.onStage || f.onStage.length===prior.onStage?.length && f.onStage.every(n=>prior.onStage?.includes(n)))
        && !b.reactions.length;
    })){overlap=n;break;}
  }
  const tail=beats.slice(overlap);
  const next=trimOverlap?removeOpeningEchoes(tail,past.slice(-12)):tail;
  checkShortContinuation(next,past);
  return next;
}

// A continuation sometimes inserts a few exact quotes between new opening lines.
function removeOpeningEchoes(beats:StageBeat[],past:StageFrame[]){
  const normalized=(f:StageFrame)=>f.line.replace(/[^\p{L}\p{N}]/gu,'').toLowerCase();
  const sameScene=(a:StageFrame,b:StageFrame)=>a.place===b.place && !!a.onStage && !!b.onStage
    && a.onStage.length===b.onStage.length && a.onStage.every(n=>b.onStage!.includes(n));
  let cursor=0;
  const echoes=new Map<number,StageFrame>(),quotes=new Set<string>();
  for(let i=0;i<Math.min(8,beats.length-1);i++){
    const beat=beats[i]!,f=beat.frame,text=normalized(f);
    if(text.length<6 || f.event || f.transition || f.motion || f.choices.length || beat.reactions.length || beats[i-1]?.reactions.length)continue;
    const j=past.findIndex((older,index)=>index>=cursor && older.speaker===f.speaker && sameScene(older,f) && normalized(older)===text);
    if(j<0)continue;
    cursor=j+1;echoes.set(i,past[j]!);quotes.add(f.speaker+'\n'+text);
  }
  if(quotes.size<2 || beats.length-echoes.size<3)return beats;
  const kept:StageBeat[]=[];let actions:string[]=[],scene:StageFrame|undefined;
  for(const [i,beat] of beats.entries()){
    const f=beat.frame,prior=echoes.get(i);
    if(scene && !sameScene(scene,f))return beats;
    if(prior){
      if(f.narration && f.narration!==prior.narration){actions.push(f.narration);scene=f;}
    }else if(actions.length){
      const narration=[...actions,f.narration].filter(Boolean).join('\n');
      if(narration.length>320)return beats;
      kept.push({...beat,frame:{...f,narration}});actions=[];scene=undefined;
    }else kept.push(beat);
  }
  return kept;
}
