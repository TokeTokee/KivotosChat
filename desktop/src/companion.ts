import type { Mode, Post, Role, Workspace } from './model.ts';

export type ContactPolicy = { min: number; max: number; limit: number; start: number; end: number; lane: Mode | 'follow' | 'ai'; startMinute?:number; endMinute?:number; focus?:string; maxUnanswered?:number; extraParts?:number; eventLimit?:number; eventChance?:number;lifeEvents?:boolean;lifeMedia?:boolean;lifePython?:boolean };
export type ActorPolicy = { enabled?: boolean; posts?: boolean; custom?: ContactPolicy };
export type CompanionConfig = { birthday?:string;festivalGreetingByIntensity?:Record<string,boolean>;intensity?:'base'|'plus'|'pro'; enabled: boolean; background: boolean; defaults: ContactPolicy; actors: Record<string, ActorPolicy>;
  offline?: ContactPolicy; offlineActors?: Record<string,ContactPolicy>;
  chance: number; roleMin: number; roleMax: number; userMin: number; userMax: number; welcomeMin: number; welcomeMax: number; window: number };
export type ContactRuntime = { due: number; day: string; used: number };
export const defaultPolicy = (): ContactPolicy => ({ min: 5, max: 15, limit: 100, start: 9, end: 22, lane: 'dialogue' });
export const defaultCompanion = (): CompanionConfig => ({
  intensity:'pro', enabled: true, background: false, defaults: defaultPolicy(), actors: {}, chance: 20, roleMin: 4, roleMax: 8,
  userMin: 6, userMax: 12, welcomeMin: 6, welcomeMax: 10, window: 30,
});
export const randomBetween = (min: number, max: number) => min + Math.floor(Math.random() * (max - min + 1));
const desktopRolePattern = /^([0-9a-f]{8})-([0-9a-f]{4})-8dc1-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
function validGrant(grant:Role['senderGrant']){
  return !!grant&&Number.isSafeInteger(grant.epoch)&&grant.epoch>0&&/^(phone|[0-9a-f]{12})$/.test(grant.owner);
}
export function rememberedGrant(roleId:string,grant?:Role['senderGrant'],remember=false):Role['senderGrant']{
  if(typeof localStorage==='undefined')return grant;
  const key='kivotos-role-handoff/'+roleId;
  const raw=localStorage.getItem(key);
  const prior=raw?JSON.parse(raw) as Role['senderGrant']:undefined;
  if(prior&&validGrant(prior)&&(!validGrant(grant)||prior.epoch>grant!.epoch || prior.epoch===grant!.epoch && prior.owner>=grant!.owner))return prior;
  if(remember&&validGrant(grant))localStorage.setItem(key,JSON.stringify(grant));
  return grant;
}
export function senderDevice(roleId: string, installation: string, grant?:Role['senderGrant']) {
  grant=rememberedGrant(roleId,grant);
  if(grant && Number.isSafeInteger(grant.epoch)&&grant.epoch>0 && /^(phone|[a-f0-9]{12})$/.test(grant.owner))
    return grant.owner==='phone'?'phone':grant.owner===installation?'desktop':'other';
  const parts = roleId.match(desktopRolePattern);
  if (!parts) return 'phone';
  return parts[1]! + parts[2]! === installation ? 'desktop' : 'other';
}
let ephemeral = '';
export function installationId() {
  // This marker stays outside workspace backups and sync packets.
  if (typeof localStorage === 'undefined') return ephemeral ||= crypto.randomUUID().replace(/-/g, '').slice(0, 12);
  const key = 'kivotos-sender-installation';
  let id = localStorage.getItem(key) ?? '';
  if (!/^[a-f0-9]{12}$/.test(id)) {
    id = crypto.randomUUID().replace(/-/g, '').slice(0, 12);
    localStorage.setItem(key, id);
  }
  return id;
}
export function desktopRoleId() {
  const install = installationId();
  return install.slice(0, 8) + '-' + install.slice(8) + '-8dc1' + crypto.randomUUID().slice(18);
}
export function policyValid(p: ContactPolicy) {
  const optional=(v:number|undefined,lo:number,hi:number)=>v===undefined||Number.isInteger(v)&&v>=lo&&v<=hi;
  return !!p && optional(p.startMinute,0,59) && optional(p.endMinute,0,59) && (p.focus===undefined || typeof p.focus==='string' && p.focus.length<=400) && optional(p.maxUnanswered,1,10)&&optional(p.extraParts,0,4)&&optional(p.eventLimit,0,30)&&optional(p.eventChance,0,100)&&
    [p.lifeEvents,p.lifeMedia,p.lifePython].every(v=>v===undefined||typeof v==='boolean')&& Number.isInteger(p.min) && Number.isInteger(p.max) && p.min >= 1 && p.max <= 1440 && p.min <= p.max &&
    Number.isInteger(p.limit) && p.limit >= 1 && p.limit <= 500 && Number.isInteger(p.start) && Number.isInteger(p.end) &&
    p.start >= 0 && p.start < 24 && p.end >= 0 && p.end < 24 && ['dialogue','story','follow','ai'].includes(p.lane);
}
export function configValid(c: CompanionConfig) {
  const range = (n: number, min: number, max: number) => Number.isInteger(n) && n >= min && n <= max;
  return !!c && (c.intensity===undefined || ['base','plus','pro'].includes(c.intensity)) && typeof c.enabled === 'boolean' && typeof c.background === 'boolean' && policyValid(c.defaults) &&
    !!c.actors && typeof c.actors === 'object' && !Array.isArray(c.actors) &&
    Object.values(c.actors).every(a => a && typeof a === 'object' && (!a.custom || policyValid(a.custom))) &&
    (!c.offline || policyValid(c.offline)) && (!c.offlineActors || Object.values(c.offlineActors).every(policyValid)) &&
    range(c.chance, 0, 100) && range(c.roleMin, 1, 50) && range(c.roleMax, c.roleMin, 50) &&
    range(c.userMin, 1, 50) && range(c.userMax, c.userMin, 50) && range(c.welcomeMin, 1, c.userMax) &&
    range(c.welcomeMax, c.welcomeMin, c.userMax) && range(c.window, 1, 180);
}
export function allowedHour(p: ContactPolicy, hour: number, minute=0) {
  const start=p.start*60+(p.startMinute??0),end=p.end*60+(p.endMinute??0),now=hour*60+minute;
  if (start===end) return true;
  return start<end ? now>=start && now<end : now>=start || now<end;
}
export function nextContact(p: ContactPolicy, now: number) {
  return now + randomBetween(p.min * 60, p.max * 60) * 1000;
}
export function newPost(author: string, world: string, text: string, rules = defaultCompanion(), desktopReactions = true): Post {
  const mine = author === 'local-user';
  const target = mine ? randomBetween(rules.welcomeMin, rules.welcomeMax) : 0;
  return { id: desktopReactions ? desktopRoleId() : crypto.randomUUID(), author, world, text, at: Date.now(), comments: [], liked: false, roleLikes: {},
    randomLimit: Math.max(target, mine ? randomBetween(rules.userMin, rules.userMax) : randomBetween(rules.roleMin, rules.roleMax)),
    welcomeTarget: target, welcomeMinutes: target ? rules.window : 0 };
}
export function eligiblePost(post: Post, actor: Role, config: CompanionConfig) {
  const comments = post.comments.filter(c => c.author && c.author !== 'local-user' && !c.direct);
  return post.world === actor.world && comments.length < (post.randomLimit ?? (post.author === 'local-user' ? config.userMin : config.roleMin));
}
export function welcomeDue(post: Post, config: CompanionConfig, now: number) {
  const window = (post.welcomeMinutes || config.window) * 60000;
  if (post.author !== 'local-user' || !post.welcomeTarget || now < post.at || now > post.at + window) return false;
  const count = post.comments.filter(c => c.author && c.author !== 'local-user' && !c.direct).length;
  return count < post.welcomeTarget && now >= post.at + count / post.welcomeTarget * window;
}
export function onlinePolicy(cfg:CompanionConfig,id:string):ContactPolicy {
  const selected=cfg.actors[id]?.custom??cfg.defaults;
  return cfg.intensity==='plus'?{...selected,min:30,max:60,limit:8}:selected;
}
export function eligibleActors(work: Workspace, cfg: CompanionConfig, install: string, now: number) {
  if (!cfg.enabled || cfg.intensity==='base') return [];
  return work.conversations.filter(role => role.world === work.selectedWorld && role.kind === 'role' && !role.temporary && !role.muted &&
    senderDevice(role.id, install,role.senderGrant) === 'desktop' && cfg.actors[role.id]?.enabled !== false &&
    allowedHour(cfg.actors[role.id]?.custom ?? cfg.defaults, new Date(now).getHours(),new Date(now).getMinutes()) &&
    !work.drafts[role.id + ':dialogue'] && !work.drafts[role.id + ':story']);
}

const gregorian = new Intl.DateTimeFormat('sv-SE',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',hourCycle:'h23'});
const lunar = new Intl.DateTimeFormat('en-US-u-ca-chinese',{timeZone:'Asia/Shanghai',month:'numeric',day:'numeric'});
const fixedFestivals:Record<string,string>={'01-01':'元旦','02-14':'情人节','03-08':'妇女节','05-01':'劳动节','06-01':'儿童节','10-01':'国庆节','10-31':'万圣节','12-24':'平安夜','12-25':'圣诞节'};
const lunarFestivals:Record<string,string>={'1-1':'春节','1-15':'元宵节','5-5':'端午节','7-7':'七夕','8-15':'中秋节','9-9':'重阳节'};
export function calendarGreeting(config:CompanionConfig,date:Date){
  const parts=Object.fromEntries(gregorian.formatToParts(date).map(p=>[p.type,p.value]));
  const md=parts.month+'-'+parts.day,day=parts.year+'-'+md;
  if(Number(parts.hour)<9)return;
  const occasions:string[]=[];
  if(config.birthday===md)occasions.push('生日');
  if(config.festivalGreetingByIntensity?.[config.intensity??'pro']!==false){
    const cn=Object.fromEntries(lunar.formatToParts(date).map(p=>[p.type,p.value]));
    const festivals=[fixedFestivals[md],lunarFestivals[cn.month+'-'+cn.day]];
    for(const festival of festivals)if(festival)occasions.push(festival);
  }
  if(occasions.length)return {day,occasion:occasions.join('、')};
}
