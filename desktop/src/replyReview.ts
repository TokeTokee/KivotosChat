export const defaultPhrases=['我无法','无法协助','无法满足','无法生成','无法参与','不能提供','抱歉，我','作为(一个)?AI','安全准则','内容政策',"I can't",'I cannot',"I won't","I'm sorry",'I am unable','as an AI','content policy','safety guidelines'];
export type ReviewConfig={enabled:boolean;maxRetries:number;minChars:number;phrases:string[]};
export type ReplyRecord={at:number;model:string;finishReason:string;matched:string;text:string;promptBytes:number;attempt:number};
export function clampReviewRetries(n:number){return Number.isFinite(n)?Math.max(0,Math.min(5,Math.floor(n))):1}
export function plainChatText(raw:string){
  const text=raw.trim();
  if(text.startsWith('{')&&text.endsWith('}'))try{
    const obj=JSON.parse(text);
    for(const field of [obj.response,obj.message])if(typeof field==='string'&&field.trim())return field.trim();
  }catch{/* Incomplete provider output is preserved verbatim. */}
  return raw;
}
export function matchedPhrase(text:string,finish:string,config:ReviewConfig){
  if(!config.enabled||finish.trim().toLowerCase()!=='stop')return;
  const chars=Array.from(text);
  const part=(chars.length<config.minChars?text:chars.slice(0,200).join('')).toLowerCase();
  return config.phrases.find(p=>p&&(p==='作为(一个)?AI'?/作为(?:一个)?ai/.test(part):part.includes(p.toLowerCase())));
}
export function appendRecord(rows:ReplyRecord[],r:ReplyRecord){return [...rows.slice(-49),r]}
export type RefusalAttemptResult={text:string;finishReason:string;model:string;promptBytes:number};
export async function runWithRefusalRetry(
  config:ReviewConfig,
  alive:()=>boolean,
  runAttempt:(attempt:number)=>Promise<RefusalAttemptResult>,
  hooks:{onRefused:(entry:ReplyRecord,retryIndex:number,maxRetries:number)=>void;onBeforeRetry?:(retryIndex:number,maxRetries:number)=>void},
):Promise<{ok:true;text:string;finishReason:string;model:string;promptBytes:number;attempts:number}|{ok:false;cancelled?:boolean;retries:number;attempts:number}>{
  const maxRetries=config.enabled?clampReviewRetries(config.maxRetries):0;
  for(let attempt=1;attempt<=maxRetries+1;attempt++){
    if(!alive())return {ok:false,cancelled:true,retries:attempt-1,attempts:attempt-1};
    const result=await runAttempt(attempt);
    if(!alive())return {ok:false,cancelled:true,retries:attempt-1,attempts:attempt};
    if(result.finishReason==='tool_calls')return {ok:true,...result,attempts:attempt};
    const text=plainChatText(result.text);
    const matched=matchedPhrase(text,result.finishReason,config);
    if(!matched)return {ok:true,...result,text,attempts:attempt};
    const entry:ReplyRecord={at:Date.now(),model:result.model,finishReason:result.finishReason,matched,text,promptBytes:result.promptBytes,attempt};
    hooks.onRefused(entry,attempt,maxRetries);
    if(attempt>maxRetries)return {ok:false,retries:maxRetries,attempts:attempt};
    hooks.onBeforeRetry?.(attempt,maxRetries);
  }
  return {ok:false,retries:maxRetries,attempts:maxRetries+1};
}
