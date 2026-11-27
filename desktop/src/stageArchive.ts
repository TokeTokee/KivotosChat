import type {Message} from './model';
import type {StageFrame} from './storyStage';

export type ArchiveTurn={id:string;scene:number;frame:StageFrame;answer?:string;favorite:boolean};
export function archiveTurns(messages:Message[]):ArchiveTurn[]{
  const delivered=messages.filter(m=>m.mode==='story' && !m.revoked && !m.failed);
  const answers=new Map(delivered.filter(m=>m.mine).map(m=>[m.id,m.text]));
  let previous:string|undefined,scene=0;
  return delivered.flatMap(m=>{
    if(m.mine||!m.stage)return [];
    if(previous!==m.stage.place){previous=m.stage.place;scene++;}
    return [{id:m.id,scene,frame:m.stage,answer:m.replyTo?answers.get(m.replyTo):undefined,favorite:m.favorite===true}];
  });
}
export const sceneCast=(row:ArchiveTurn)=>row.frame.onStage??[row.frame.speaker];
export function archiveMatch(row:ArchiveTurn,query:string){
  const term=query.trim();
  if(!term)return;
  const pattern=new RegExp(term.replace(/[.*+?^{}()|[\]\\]/g,'\\$&'),'iu');
  const fields=[[row.frame.speaker,row.frame.line],['我',row.answer??''],['旁白',row.frame.narration],
    ['发言人',row.frame.speaker],['地点',row.frame.place],...sceneCast(row).map(name=>['在场',name])];
  for(const [source,text] of fields){
    if(!text)continue;
    const found=pattern.exec(text);
    if(!found)continue;
    const before=Array.from(text.slice(0,found.index)), after=Array.from(text.slice(found.index+found[0].length));
    return {source,excerpt:(before.length>22?'…':'')+before.slice(-22).join('')+found[0]+after.slice(0,38).join('')+(after.length>38?'…':'')};
  }
}
export function filterArchive(rows:ArchiveTurn[],query:string,stars:boolean){
  const term=query.trim();
  return rows.filter(row=>(!stars||row.favorite)&&(!term||archiveMatch(row,term)!==undefined));
}
export function stageScript(world:string,role:string,rows:ArchiveTurn[]){
  const plain=(s:string)=>s.replace(/[\\`*_{}\[\]()<>#!|~&]/g,'\\$&');
  const lines=['# '+plain(role),'',plain(world),''];
  let scene=0;
  for(const row of rows){
    if(row.scene!==scene){scene=row.scene;lines.push('## 第 '+scene+' 场 · '+plain(row.frame.place),'');}
    if(row.answer)lines.push('**我**　'+plain(row.answer),'');
    lines.push(plain(row.frame.narration),'','**'+plain(row.frame.speaker)+'**　'+plain(row.frame.line),'');
  }
  return lines.join('\n')+'\n';
}

export function stageQuotePrefix(text:string,limit:number) {
  return text.slice(0,limit).replace(/[\uD800-\uDBFF]$/u,'');
}
export function directorExcerpt(row:ArchiveTurn) {
  const clip=(value:string,limit:number)=>value.length<=limit?value:stageQuotePrefix(value,limit-1)+'…';
  return '接续在'+row.frame.place+'发生的这段往事：'+(row.answer?'老师说「'+clip(row.answer,220)+'」，':'')+row.frame.speaker+'说「'+clip(row.frame.line,320)+'」。';
}
export function playedScenes(turns:ArchiveTurn[]){
  const last=turns[turns.length-1]?.scene;
  if(last===undefined)return [];
  const excerpt=(text:string,limit:number)=>{
    const chars=Array.from(text.trim().replace(/\s+/gu,' '));
    return chars.length<=limit?chars.join(''):chars.slice(0,limit-1).join('')+'…';
  };
  const scenes=[];
  let end=turns.length;
  while(end>0 && turns[end-1]!.scene>last-3){
    const row=turns[end-1]!;
    let start=end-1;
    let answer=row.answer?.trim();
    while(start>0 && turns[start-1]!.scene===row.scene){
      start--;
      if(!answer)answer=turns[start]!.answer?.trim();
    }
    scenes.push({number:row.scene,place:excerpt(row.frame.place,40),cast:sceneCast(row).slice(0,3).map(n=>excerpt(n,32)),
      answer:answer?excerpt(answer,64):undefined,speaker:excerpt(row.frame.speaker,32),line:excerpt(row.frame.line,80)});
    end=start;
  }
  return scenes.reverse();
}
export function playedSceneText(scene:ReturnType<typeof playedScenes>[number]){
  return ['第 '+scene.number+' 场 · '+scene.place+' · 画面中 '+scene.cast.join('、'),...(scene.answer?['我　'+scene.answer]:[]),scene.speaker+'　'+scene.line].join('\n');
}
