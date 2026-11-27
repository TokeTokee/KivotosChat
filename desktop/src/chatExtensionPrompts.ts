type Message = {role:string;content:string};
type Part = Message & {key:string;depth:number;position?:string;outlet?:string;
  anchor?:{index?:number;target?:string;occurrence?:number;suffix?:string;after?:boolean}};
type Collect = (history:string[])=>Promise<unknown>;
const rooms=new Map<string,Set<Collect>>();

export function listenChatPrompts(room:string,collect:Collect) {
  let set=rooms.get(room);
  if(!set){set=new Set();rooms.set(room,set)}
  set.add(collect);
  return ()=>{set.delete(collect);if(!set.size)rooms.delete(room)};
}
export function hasChatPrompts(room:string){return rooms.has(room)}

export async function withChatPrompts<T extends Message>(room:string,messages:T[],onRewrite?:(before:T,after:T,expand:(text:string)=>string)=>void,layout?:Record<string,number>):Promise<(T|Message)[]> {
  const active=rooms.get(room);
  if(!active?.size)return messages;
  const history=messages.filter(m=>m.role!=='system').slice(-24).map(m=>m.content.slice(-1200));
  const collected=await Promise.all([...active].map(async fn=>{
    try{return await fn(history)}catch{return []}
  }));
  const seen=new Set<string>(),at=new Map<number,Message[]>();
  const outlets=new Map<string,string[]>();
  let budget=20000;
  const floor=messages.findIndex(row=>row.role!=='system');
  for(const batch of collected){
    if(!Array.isArray(batch))continue;
    for(const part of batch.slice(0,128) as Part[]){
      if(!part || !['user','assistant','system'].includes(part.role) || typeof part.content!=='string' || !part.content || part.content.length>budget
        || !Number.isInteger(part.depth)||part.depth<0||typeof part.key!=='string'||!part.key||seen.has(part.key))continue;
      seen.add(part.key);budget-=part.content.length;
      if(part.position==='outlet'){
        if(part.outlet){const list=outlets.get(part.outlet)??[];list.push(part.content);outlets.set(part.outlet,list)}
        continue;
      }
      const anchor=part.anchor;
      let i=Math.max(floor<0?messages.length:floor,messages.length-part.depth);
      const slot=part.position&&layout?.[part.position];
      if(typeof slot==='number'&&Number.isSafeInteger(slot)&&slot>=0&&slot<=messages.length)i=slot;
      else if(part.position==='before_character_definition')i=0;
      if(anchor){
        if(Number.isSafeInteger(anchor.index))i=Math.max(0,Math.min(messages.length,anchor.index!-1));
        else{
          let remaining=anchor.occurrence??1;
          const match=messages.findIndex(m=>anchor.target?m.role===anchor.target&&--remaining===0:!!anchor.suffix&&m.content.endsWith(anchor.suffix));
          if(match<0)continue;
          i=match+Number(!!anchor.after);
        }
      }
      if(!at.has(i))at.set(i,[]);
      at.get(i)!.push({role:part.role,content:part.content});
    }
  }
  if(!at.size&&!outlets.size)return messages;
  let available=20000-[...at.values()].flat().reduce((sum,part)=>sum+part.content.length,0);
  const safeExpand=(text:string)=>{
    return text.replace(/\{\{\s*outlet::([^{}]+?)\s*\}\}/gi,(token,name:string)=>{
      const replacement=outlets.get(name)?.join('\n');
      if(replacement===undefined||replacement.length>available)return token;
      available-=replacement.length;return replacement;
    });
  };
  const rewrite=<M extends Message>(m:M,original:boolean):M=>{
    if(!outlets.size||!m.content.includes('{{'))return m;
    const content=safeExpand(m.content);if(content===m.content)return m;
    const next={...m,content};if(original)onRewrite?.(m as unknown as T,next as unknown as T,safeExpand);return next;
  };
  return messages.flatMap((row,i):Message[]=>[...(at.get(i)??[]).map(p=>rewrite(p,false)),rewrite(row,true)]).concat((at.get(messages.length)??[]).map(p=>rewrite(p,false)));
}
