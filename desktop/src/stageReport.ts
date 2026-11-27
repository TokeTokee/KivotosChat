export type StageUsage={input?:number;output?:number;cached?:number};
export type StageSample={world:string;owner:string;model:string;action:string;elapsed:number;result:string;usage?:StageUsage};

export function unpackStageResponse(response:unknown):{text?:string;error?:string;usage?:StageUsage}{
  if(typeof response==='string')return {text:response};
  if(!response||typeof response!=='object')return {error:'接口未返回短段正文。'};
  const data=response as {text?:unknown;error?:unknown;usage?:Partial<Record<keyof StageUsage,unknown>>};
  const count=(n:unknown)=>typeof n==='number' && Number.isInteger(n) && n>=0 && n<=2147483647?n:undefined;
  const input=count(data.usage?.input),cached=count(data.usage?.cached);
  return {text:typeof data.text==='string'?data.text:undefined,error:typeof data.error==='string'?data.error:undefined,
    usage:{input,output:count(data.usage?.output),cached:input!==undefined && cached!==undefined && cached>input?undefined:cached}};
}
export function stageReport(rows:readonly StageSample[],waits:string[]=[]){
  if(!rows.length)return '本次运行尚无短线性请求记录。';
  const covered=rows.filter(r=>r.usage?.input!==undefined && r.usage.cached!==undefined);
  const inputs=covered.reduce((n,r)=>n+r.usage!.input!,0),hits=covered.reduce((n,r)=>n+r.usage!.cached!,0);
  const rate=inputs?(100*hits/inputs).toFixed(1)+'%':'未提供';
  return ['最近 '+rows.length+' 次请求 · 输入缓存命中率 '+rate+'（有数据 '+covered.length+'/'+rows.length+'）',...waits.filter(Boolean),
    ...rows.map(r=>r.action+' · '+r.model+' · '+(r.elapsed/1000).toFixed(1)+' 秒 · '+r.result+'\n输入 '+(r.usage?.input??'—')+' · 输出 '+(r.usage?.output??'—')+' · 缓存命中 '+(r.usage?.cached??'—'))].join('\n\n');
}
