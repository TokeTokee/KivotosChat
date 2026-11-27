import {invoke} from '@tauri-apps/api/core';
export type BatchInput = {name:string;text:string};
export type Batch = {
  id:string; server:string; world:string; at:number; backend:'cloud'|'hermes'; target:'auto'|'android'; context:string;
  inputs:BatchInput[]; tasks:{id:string;goal:string;accepted:boolean}[];
};
export type BatchFile = {jobId:string;idx:number;name:string;size:number;sha256:string};
export type JobStatus = {id:string;state:string;displayState:string;title:string;error:string;files:BatchFile[]};
type Rpc = (body:Record<string,unknown>)=>Promise<unknown>;
const uuid = /^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$/;

export function batchInputs(inputs:BatchInput[]) {
  if(inputs.length>5 || new Set(inputs.map(f=>f.name)).size!==inputs.length || inputs.reduce((n,f)=>n+f.text.length,0)>6000)
    throw new Error('输入最多 5 份，名称须各不相同，合计最多 6,000 字。');
  if(inputs.some(f=>!/^([\w\u3400-\u9fff ()-]{1,80})\.(txt|csv|json|md|tsv)$/i.test(f.name) || f.text.includes('\0')))
    throw new Error('请选择名称有效的 TXT、CSV、JSON、Markdown 或 TSV 文本文件。');
  return inputs.map(({name,text})=>({name,text}));
}
export function makeBatch(server:string,world:string,goals:string,inputs:BatchInput[],backend:Batch['backend'],target:Batch['target'],context=''):Batch {
  const rows=goals.split(/\r?\n/).map(s=>s.trim()).filter(Boolean);
  if(!rows.length || rows.length>5 || rows.some(s=>s.length>1600))throw new Error('每行填写一项独立任务，最多 5 项，每项最多 1,600 字。');
  if(context.length>8000 || context.includes('\0'))throw new Error('角色上下文过长或包含无效字符。');
  return {id:crypto.randomUUID(),server,world,at:Date.now(),backend,target,context:backend==='hermes'?context:'',
    inputs:batchInputs(inputs),tasks:rows.map(goal=>({id:crypto.randomUUID(),goal,accepted:false}))};
}
export async function submitBatch(batch:Batch,rpc:Rpc,save:(batch:Batch)=>Promise<void>,active:()=>boolean) {
  // Persist all identifiers and their original payloads before the first externally visible call.
  await save(batch);
  for (const task of batch.tasks) {
    if(!active())return;
    if(task.accepted)continue;
    const response=await rpc({action:'create',id:task.id,prompt:task.goal,inputs:batch.inputs,
      generationBackend:batch.backend,executionTarget:batch.target,hermesContext:batch.context}) as {accepted:boolean;id:string};
    if(response?.accepted!==true || response.id!==task.id)throw new Error('未收到匹配的登记回执，请用原编号继续。');
    task.accepted=true;
    await save(batch);
  }
}
export async function readBatchStatus(batch:Batch,rpc:Rpc) {
  const ids=batch.tasks.map(task=>task.id);
  const result=await rpc({action:'mobile-status',ids}) as {mobileTaskStatusVersion:number;jobs:JobStatus[]};
  if(result?.mobileTaskStatusVersion!==1 || !Array.isArray(result.jobs) || result.jobs.some(j=>!j || !ids.includes(j.id) ||
    typeof j.state!=='string' || typeof j.displayState!=='string' || !Array.isArray(j.files) ||
    j.files.some(f=>!f || !uuid.test(f.jobId) || !Number.isSafeInteger(f.idx) || f.idx<0 ||
      !/^[a-f0-9]{64}$/.test(f.sha256) || typeof f.name!=='string' || !Number.isSafeInteger(f.size) || f.size<0)))
    throw new Error('服务器返回了无法核验的任务状态。');
  return Object.fromEntries(result.jobs.map(job=>[job.id,job]));
}
export async function batchKey(server:string,world:string) {
  const digest=await crypto.subtle.digest('SHA-256',new TextEncoder().encode(JSON.stringify([server,world])));
  return 'sync_batches_'+Array.from(new Uint8Array(digest),n=>n.toString(16).padStart(2,'0')).join('');
}

let writing:Promise<void>=Promise.resolve();
export async function batchHistory(server:string,world:string) {
  await writing;
  return await invoke<Batch[]|null>('sync_read_local',{name:await batchKey(server,world)}) ?? [];
}
export function storeBatch(batch:Batch) {
  const snapshot=JSON.parse(JSON.stringify(batch)) as Batch;
  const write=writing.then(async()=>{
    const name=await batchKey(snapshot.server,snapshot.world);
    const list=await invoke<Batch[]|null>('sync_read_local',{name}) ?? [];
    const before=list.find(b=>b.id===snapshot.id);
    for(const task of snapshot.tasks)if(before?.tasks.some(t=>t.id===task.id && t.accepted))task.accepted=true;
    const rest=list.filter(b=>b.id!==snapshot.id);
    const completed=rest.filter(b=>b.tasks.every(t=>t.accepted)).slice(0,20);
    const retained=rest.filter(b=>completed.includes(b) || b.tasks.some(t=>!t.accepted));
    await invoke('sync_write_local',{name,value:[snapshot,...retained]});
  });
  writing=write.catch(()=>{});
  return write;
}
