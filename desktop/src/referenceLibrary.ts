import { isId, isObject, type Mode, type Role, type Workspace } from './model.ts';

export type ReferenceFile = { id: string; name: string; text: string; enabled: boolean; role?:string; scope?:Mode|'both' };
export type Passage = { file: string; name: string; start: number; text: string };
export const fileChars = 128000;
export function validReference(value:unknown): value is ReferenceFile {
  return isObject(value) && isId(value.id) && typeof value.name==='string' && value.name.length<=120 &&
    typeof value.text==='string' && value.text.length<=fileChars && typeof value.enabled==='boolean';
}
export function passages(files:ReferenceFile[], query:string){
  const lower=query.toLowerCase();
  const words=lower.match(/[a-z0-9_]{2,}|[\p{Script=Han}]+/gu)??[];
  const terms=new Set(words.flatMap(w=>/^\p{Script=Han}/u.test(w)?
    Array.from(w.slice(1)).map((_,i)=>w.slice(i,i+2)): [w]));
  if(!terms.size)return [];
  const top:{score:number;passage:Passage}[]=[];
  for(const file of files.filter(f=>f.enabled)){
    const named=lower.includes(file.name.toLowerCase());
    for(let start=0;start<file.text.length;start+=420){
      const text=file.text.slice(start,start+460), part=text.toLowerCase();
      let score=named?2:0;
      for(const term of terms)if(part.includes(term))score+=Math.min(term.length,8);
      if(score>0)top.push({score,passage:{file:file.id,name:file.name,start,text}});
    }
  }
  return top.sort((a,b)=>b.score-a.score).slice(0,3).map(r=>r.passage);
}
export function turnPassages(work:Workspace,room:Role,mode:Mode,through?:string){
  const last=through?room.messages.findIndex(m=>m.id===through):room.messages.length-1;
  const lines=room.messages.slice(0,last+1).filter(m=>!m.revoked&&!m.failed&&
    (m.mode===mode || mode==='story'&&work.carryStoryContext)).slice(-3);
  return passages((work.worlds.find(w=>w.id===room.world)?.library??[]).filter(f=>(!f.role||f.role===room.id)&&(!f.scope||f.scope==='both'||f.scope===mode)),lines.map(m=>m.text.slice(-300)).join(' '));
}
