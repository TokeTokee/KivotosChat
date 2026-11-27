export function installPersonas(host,api,observe){
  const key={bucket:'personas',name:'profiles'},signal='kivotos:tavern-helper:personas';
  const owner=host.current.room.slice(0,host.current.room.lastIndexOf(':')),baseId='kivotos-user.png',urls=new Map();
  const blank=(name,id)=>({avatar_id:id,avatar:id,name,title:'',description:'',position:0,depth:4,role:0,lorebook:'',connections:[],is_default:false});
  const native=()=>blank(host.current.user,baseId);
  let profiles=[],notify=()=>{},queue=Promise.resolve();
  const read=()=>host.request('storage',{...key,action:'read'});
  function serial(f){const task=queue.then(f);queue=task.catch(()=>{});return task}
  function refresh(list){
    for(const u of urls.values())URL.revokeObjectURL(u);urls.clear();profiles=list;notify();
  }
  const reload=()=>serial(async()=>refresh((await read())?.value??[]));observe(signal,reload);
  const all=list=>list.some(p=>p.avatar_id===baseId)?list:[native(),...list];
  const selected=list=>all(list).find(p=>p.connections.some(c=>[owner,owner+'.png',host.current.name,host.current.name+'.png'].includes(c.id)))??
    all(list).find(p=>p.is_default)??all(list).find(p=>p.avatar_id===baseId);
  function pick(list,id){
    if(id==='current')return selected(list);
    const rows=all(list);const byId=rows.find(p=>p.avatar_id===id);if(byId)return byId;
    const named=rows.filter(p=>p.name===id);if(named.length>1)throw Error('用户身份名称重复，请使用头像 ID');
    return named[0];
  }
  async function change(fn){return serial(async()=>{
    const before=await read(),list=before?.value??[],value=await fn(list);
    await host.request('storage',{...key,action:'write',revision:before?.revision??null,value:list});
    refresh(list);host.post('event',{name:signal,args:[]});return structuredClone(value);
  })}
  function validate(p){
    if(typeof p.name!=='string'||!p.name.trim()||p.name.length>200||typeof p.description!=='string'||p.description.length>18000||
      typeof p.avatar_id!=='string'||!p.avatar_id||!Array.isArray(p.connections)||p.connections.some(c=>!['character','group'].includes(c?.type)||typeof c.id!=='string'))throw Error('用户身份格式无效');
    if(typeof p.avatar!=='string'&&(!(p.avatar instanceof Blob)||p.avatar.size>8*1024*1024))throw Error('用户头像需要图片或已有的头像 ID');
    if(!Number.isInteger(p.depth)||p.depth<0||![0,1,2].includes(p.role))throw Error('用户身份提示词位置无效');
  }
  function store(list,p){validate(p);if(p.is_default)for(const row of list)if(row.avatar_id!==p.avatar_id)row.is_default=false;
    const i=list.findIndex(row=>row.avatar_id===p.avatar_id);if(i<0)list.push(p);else list[i]=p}
  api.getPersonaNames=()=>all(profiles).map(p=>p.name);
  api.getPersonaIds=()=>all(profiles).map(p=>p.avatar_id);
  api.getCurrentPersonaName=()=>selected(profiles).name;
  api.getCurrentPersonaId=()=>selected(profiles).avatar_id;
  api.getPersona=id=>{const p=pick(profiles,id);if(!p)throw Error('找不到用户身份 '+id);return structuredClone(p)};
  api.getPersonaAvatarPath=(id='current')=>{let p;try{p=pick(profiles,id)}catch{return null}if(!p)return null;
    if(typeof p.avatar==='string')return /^(?:https:\/\/|data:image\/|blob:)/.test(p.avatar)?p.avatar:null;
    if(!urls.has(p.avatar_id))urls.set(p.avatar_id,URL.createObjectURL(p.avatar));return urls.get(p.avatar_id)};
  function create(name,patch={},replace){return change(list=>{
    if(!replace&&name==='current')return false;
    const old=pick(list,name)??(patch.avatar_id?pick(list,patch.avatar_id):null);
    if(old&&!replace)return false;
    const id=old?.avatar_id??patch.avatar_id??(name.endsWith('.png')?name:name+'.png');
    const result={...(old??blank(name.replace(/\.png$/,''),id)),...patch,avatar_id:id};
    store(list,result);return !old;
  })}
  api.createPersona=(name,v)=>create(name,v,false);
  api.createOrReplacePersona=(name,v)=>create(name,v,true);
  api.replacePersona=(id,v)=>change(list=>{const old=pick(list,id);if(!old)throw Error('找不到用户身份');store(list,{...old,...v,avatar_id:old.avatar_id})});
  api.updatePersonaWith=(id,f)=>change(async list=>{const old=pick(list,id);if(!old)throw Error('找不到用户身份');const result={...await f(structuredClone(old)),avatar_id:old.avatar_id};store(list,result);return result});
  api.deletePersona=id=>change(list=>{const row=pick(list,id);const i=list.findIndex(p=>p.avatar_id===row?.avatar_id);if(i<0)return false;list.splice(i,1);return true});
  const active=()=>{const p=selected(profiles);return p.name!==host.current.user||!!p.description||!!p.lorebook};
  return {ready:reload,active,changed:fn=>{notify=fn},book:()=>selected(profiles).lorebook,prompts:()=>{
    if(!active())return [];const p=selected(profiles);
    return [{key:'persona:'+p.avatar_id,role:['system','user','assistant'][p.role],depth:p.depth,content:'当前用户：'+p.name+(p.description?'\n'+p.description:'')}];
  }};
}
