import { invoke } from '@tauri-apps/api/core';
import { ref } from 'vue';
import { activeTier, serviceConfig } from './remoteBackend.ts';
import { defaultPolicy, installationId, senderDevice, type CompanionConfig } from './companion.ts';
import type { Message, Role, Workspace } from './model';

type Binding = { server:string; enabled:boolean; confirmed:boolean; effectiveEnabled?:boolean };
type Receipt = { state:{enabled:boolean}; messages:{id:string;text:string;mode:string;time:number}[] };
const prefix='kivotos-hosted-';
export const hostRevision = ref(0);
export function binding(id: string): Binding | undefined {
  const raw = localStorage.getItem(prefix+id);
  return raw ? JSON.parse(raw) : undefined;
}
export function forgetUnconfirmedHosting(id:string) {
  if (pending.has(id)||pollingRoles.has(id)||binding(id)?.confirmed!==false) return;
  localStorage.removeItem(prefix+id);
  leases.delete(id);
  signatures.delete(id);
  versions.set(id,++hostRevision.value);
}
function saveBinding(id:string, value:Binding) {
  localStorage.setItem(prefix+id,JSON.stringify(value)); versions.set(id,++hostRevision.value);
}
const versions = new Map<string,number>();
const leases = new Map<string,{clock:number;wall:number;server:string;permit:symbol}>();
const pending = new Set<string>();
const pollingRoles = new Set<string>();
export function deliveryPermit(id:string): symbol | string | undefined {
  const hosted = binding(id);
  if (pending.has(id)) return;
  if (!hosted || (!hosted.enabled && hosted.confirmed)) return 'local-' + (versions.get(id) ?? 0);
  const lease = leases.get(id);
  if (activeTier.value===3 && hosted.enabled && hosted.confirmed && lease && lease.server===hosted.server &&
    performance.now()<lease.clock && Date.now()<lease.wall) return lease.permit;
}
export const canContact = (id:string) => deliveryPermit(id)!==undefined;
const rpc = <T>(service: string, body: unknown, server: string) =>
  invoke<T>('companion_rpc',{ service:'outreach-'+service, body, expectedServer:server });
function payload(role:Role, work:Workspace, config:CompanionConfig, enabled:boolean) {
  const p=config.offlineActors?.[role.id] ?? config.offline ?? defaultPolicy();
  if ((p.start===p.end && (p.startMinute??0)===(p.endMinute??0)) || p.limit>100) throw new Error('服务器联系的起止时间须不同，每日上限最多 100 次。');
  const messages=role.messages.filter(m=>!m.revoked && m.text.trim() && !m.failed).slice(-40).reverse();
  let budget=16000;
  const history=messages.flatMap(m=>{
    const text=m.text.slice(0,Math.min(budget,2000)); budget-=text.length;
    return text ? [{id:m.id,text,mine:m.mine,time:m.at,mode:m.mode,status:m.proactive?'proactive':'complete'}] : [];
  }).reverse();
  return { id:role.id,name:role.name.slice(0,100),persona:role.persona.slice(0,16000),memories:role.notes.slice(0,6000),
    messages:history,enabled:enabled && config.intensity!=='base',mode:p.lane==='story'?'story':p.lane==='dialogue'?'dialogue':work.mode,
    settings:{min:p.min,max:p.max,start:p.start,end:p.end,startMinute:p.startMinute??0,endMinute:p.endMinute??0,focus:p.focus??'',limit:p.limit,targetMode:p.lane==='ai'?'auto':p.lane,
      extraParts:p.extraParts??4,maxUnanswered:p.maxUnanswered??2,lifeEvents:p.lifeEvents??false,lifeMedia:p.lifeMedia??false,lifePython:p.lifePython??false,eventLimit:p.eventLimit??2,eventChance:p.eventChance??20} };
}
function collect(role:Role, result:Receipt) {
  if (!result?.state || typeof result.state.enabled!=='boolean' || !Array.isArray(result.messages)) throw new Error('服务器托管回执无效。');
  const known = new Set(role.messages.map(m=>m.id));
  const rows:Message[]=[];
  for(const row of result.messages) {
    if(!/^[\w-]{1,70}$/.test(row.id) || typeof row.text!=='string' || !Number.isSafeInteger(row.time) ||
       (row.mode!=='story' && row.mode!=='dialogue')) continue;
    const bubbles=row.text.replace(/\[\[(?:plan|make):[\s\S]*?\]\]/g,'').split('[[next]]').map(s=>s.trim()).filter(Boolean);
    const parts=bubbles.length>5 ? [...bubbles.slice(0,4),bubbles.slice(4).join('\n')] : bubbles;
    parts.forEach((text,i)=>{
      const id=i ? row.id+'-part-'+i : row.id;
      if (!known.has(id)) { known.add(id); rows.push({id,text,mine:false,mode:row.mode as Message['mode'],at:row.time,proactive:true}); }
    });
  }
  if (rows.length) role.messages=[...role.messages,...rows].sort((a,b)=>a.at-b.at);
  return !!rows.length;
}
const signatures = new Map<string,string>(), lastPoll = new Map<string,number>();
export async function configureHosting(role:Role, work:Workspace, config:CompanionConfig, enabled:boolean, current:()=>boolean) {
  if (senderDevice(role.id,installationId(),role.senderGrant)!=='desktop') throw new Error('请在角色的发送设备上设置托管。');
  if (pending.has(role.id) || pollingRoles.has(role.id)) throw new Error('正在等待服务器回执。');
  pending.add(role.id);
  try {
    const connection = await serviceConfig();
    if (!current()) throw new Error('请重新选择角色。');
    if (!connection?.server || connection.tier!==3) throw new Error('请先保存 Pro 服务器连接。');
    const old = binding(role.id);
    if (old && old.server!==connection.server) throw new Error('请连接这个角色原来使用的托管服务器。');
    const body=payload(role,work,config,enabled);
    leases.delete(role.id);
    saveBinding(role.id,{server:connection.server,enabled,confirmed:false});
    const result=await rpc<Receipt>('sync',body,connection.server);
    if (result.state?.enabled !== body.enabled) throw new Error('服务器尚未确认托管状态。');
    saveBinding(role.id,{server:connection.server,enabled,confirmed:true,effectiveEnabled:body.enabled});
    if (current()) collect(role,result);
    signatures.set(role.id,JSON.stringify(body));
  } finally { pending.delete(role.id); }
}
const presenceDeviceId=crypto.randomUUID();
let renewing=false, polling=false;
async function renewHosting(roles:Role[],server:string,current:()=>boolean) {
  if (renewing || !roles.length) return;
  renewing=true;
  try {
    for (let start=0; start<roles.length; start+=100) {
      if (!current()) return;
      const ids=roles.slice(start,start+100).map(r=>r.id);
      const at=Date.now(), clock=performance.now();
      const epoch=new Map(ids.map(id=>[id,versions.get(id)]));
      const receipt=await rpc<{presenceVersion:number;ids:string[];online:boolean;leaseSeconds:number}>('presence',{online:true,ids,deviceId:presenceDeviceId},server);
      if (!current()) return;
      for (const id of ids) {
        if (epoch.get(id)!==versions.get(id) || pending.has(id) || !binding(id)?.enabled) continue;
        if (receipt?.presenceVersion!==1 || receipt.online!==true || !Array.isArray(receipt.ids) ||
            !(receipt.leaseSeconds>=45) || !receipt.ids.includes(id) || Date.now()>=at+40000 || performance.now()>=clock+40000) {
          leases.delete(id);
          continue;
        }
        // Only an uninterrupted lease may deliver a generation started under an earlier receipt.
        const previous=deliveryPermit(id);
        leases.set(id,{clock:clock+40000,wall:at+40000,server,permit:typeof previous==='symbol'?previous:Symbol(id)});
      }
    }
  } finally { renewing=false; }
}
async function pollHosting(role:Role,work:Workspace,cfg:CompanionConfig,server:string,current:()=>boolean,save:()=>Promise<void>) {
  if (polling || pending.has(role.id)) return;
  polling=true;
  lastPoll.set(role.id,Date.now());
  pollingRoles.add(role.id);
  try {
    const body=payload(role,work,cfg,binding(role.id)!.enabled), signature=JSON.stringify(body);
    const update=signature!==signatures.get(role.id);
    const ack=await rpc<Receipt>(update?'sync':'inbox',update?body:{id:role.id},server);
    if (current() && work.conversations.includes(role) && collect(role,ack)) await save();
    if (update) {
      if(ack.state?.enabled!==body.enabled)throw Error('服务器尚未确认主动联系设置。');
      signatures.set(role.id,signature);
      const host=binding(role.id);
      if(host && (host.effectiveEnabled??host.enabled)!==body.enabled)saveBinding(role.id,{...host,effectiveEnabled:body.enabled});
    }
  } finally {
    pollingRoles.delete(role.id);
    polling=false;
  }
}
export async function maintainHosting(work:Workspace, cfg:CompanionConfig, current:()=>boolean, save:()=>Promise<void>, configured:(role:Role)=>boolean) {
  if (activeTier.value!==3) return;
  const install=installationId();
  const roles=work.conversations.filter(r=>r.kind==='role' && senderDevice(r.id,install,r.senderGrant)==='desktop' && binding(r.id)?.confirmed && binding(r.id)?.enabled && !pending.has(r.id));
  if (!roles.length) return;
  const connection=await serviceConfig();
  if (!current() || connection?.tier!==3 || !connection?.server) return;
  const matching=roles.filter(r=>binding(r.id)?.server===connection.server);
  const now=Date.now(), mono=performance.now();
  const active=matching.filter(r=>{
    const lease=leases.get(r.id);
    return r.world===work.selectedWorld && configured(r) && !r.muted && cfg.intensity!=='base' && cfg.enabled && cfg.actors[r.id]?.enabled!==false &&
      (!document.hidden || cfg.background) && binding(r.id)?.enabled && (!lease || Math.min(lease.clock-mono,lease.wall-now)<25000);
  });
  const poll=matching.filter(r=>binding(r.id)?.enabled && !pending.has(r.id) && now-(lastPoll.get(r.id)??0)>=30000).sort((a,b)=>(lastPoll.get(a.id)??0)-(lastPoll.get(b.id)??0))[0];
  await Promise.all([renewHosting(active,connection.server,current),
    poll ? pollHosting(poll,work,cfg,connection.server,current,save) : Promise.resolve()]);
}
