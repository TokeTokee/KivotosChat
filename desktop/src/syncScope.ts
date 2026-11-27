import { isId, isObject } from './model.ts';
export const scopeLabels = {world:'世界线设置',profile:'角色资料与会话设置',dialogue:'手机对话',story:'剧情与演出',memory:'角色记忆',relationship:'关系环',social:'动态与评论',context:'世界资料与收藏表情',files:'共享文件',addons:'酒馆脚本与资料（全部角色）'} as const;
export type Side='desktop'|'phone';
export type Selection={groups:string[];roles:string[]|null};
export type Scope={rev:string;source:'merge'|Side;mirror?:boolean;desktop:Selection;phone:Selection};
export type PeerRole={id:string;name:string};
export const allSelection=():Selection=>({groups:Object.keys(scopeLabels).filter(g=>g!=='addons'),roles:null});
export const defaultScope=():Scope=>({rev:'',source:'merge',desktop:allSelection(),phone:allSelection()});
export function readScope(value:unknown):Scope {
  if(!isObject(value))return defaultScope();
  if(typeof value.rev!=='string'||!/^\d{13}-[a-f0-9-]{36}$/.test(value.rev)||!['merge','desktop','phone'].includes(String(value.source))) return defaultScope();
  const selection=(v:unknown):Selection=>{
    if(!isObject(v)||!Array.isArray(v.groups)||!(v.roles===null||Array.isArray(v.roles)))throw Error('同步范围格式无效');
    return {groups:Object.keys(scopeLabels).filter(k=>(v.groups as unknown[]).includes(k)),roles:Array.isArray(v.roles)?[...new Set(v.roles.filter(isId))].sort():null};
  };
  return {rev:value.rev,source:value.source as Scope['source'],mirror:value.mirror===true&&value.source!=='merge',phone:selection(value.phone),desktop:selection(value.desktop)};
}
export const newestScope=(a:Scope,b:Scope)=>a.rev>=b.rev?a:b;
export function permits(plan:Scope,side:Side,key:string,value:Record<string,unknown>|null,lane?:string) {
  if(plan.source!=='merge'&&plan.source!==side)return false;
  const {groups,roles}=plan[side];
  if(!groups.length)return false;
  const [kind,owner,id, ,actor]=key.split('/');
  const has=(r?:string)=>roles===null||r==='local-user'||!!r&&roles.includes(r);
  if(kind==='transfer')return groups.includes('dialogue');
  if(kind==='reset')return has(owner)&&groups.includes('memory')&&groups.includes('dialogue')&&groups.includes('story');
  if(kind==='pref')return groups.includes('profile')&&(owner==='base'||has(owner));
  if(kind==='calendar')return groups.includes('profile');
  if(kind==='addon')return roles===null&&groups.includes('addons');
  if(kind==='filepref')return groups.includes('profile')&&(owner==='global'?id==='default':owner==='room'&&has(id));
  if(kind==='world')return true;
  if(kind==='room'||kind==='grant')return has(owner);
  if(kind==='relationship')return groups.includes('relationship')&&has(owner)&&has(id);
  if(kind==='message'){const mode=value?.mode??lane;return has(owner)&&(mode==='story'||mode==='dialogue'?groups.includes(mode):groups.includes('story')&&groups.includes('dialogue'));}
  if(kind==='chapter')return groups.includes('story')&&(roles===null||!!value&&Array.isArray(value.refs)&&value.refs.every(r=>typeof r==='string'&&has(r.split('/')[0])));
  if(kind==='post'||kind==='comment'||kind==='like')return groups.includes('social')&&has(id)&&(kind!=='like'||has(actor))&&(kind!=='comment'||!value||has(String(value.author??'local-user')));
  if(kind==='media'){
    const [slot,actor]=value?[String(value.slot),String(value.owner)]:(lane??'').split('/');
    if(!slot)return roles===null&&groups.includes('context')&&groups.includes('profile');
    return has(actor)&&groups.includes(slot==='avatar'||slot==='cover'?'profile':'context');
  }
  if(kind==='wlore'||kind==='wref'||kind==='study')return groups.includes('context');
  return has(owner)&&groups.includes(kind==='memory'?'memory':'context');
}
export const allowsFile=(p:Scope,s:Side,room?:string)=> (p.source==='merge'||p.source===s)&&p[s].groups.includes('files')&&(!p[s].roles||room==='kivotos-file-transfer-assistant'||!!room&&p[s].roles.includes(room));

export const mirrorRecord=(key:string)=>!['room','world','grant','filepref','addon'].includes(key.split('/')[0]!);
