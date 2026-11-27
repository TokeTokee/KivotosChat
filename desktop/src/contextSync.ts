import {configValid,policyValid,defaultCompanion,type ContactPolicy} from './companion.ts';
import {isObject,type Workspace} from './model.ts';
import {validLore,validReview} from './conversationReview.ts';
import {validReference} from './referenceLibrary.ts';
import {validStudy,type SharedStudyTurn} from './studyHistory.ts';
import {validPreview,previewTarget,type Preview} from './mediaPreview.ts';
import {readStagePrefs} from './stageReading.ts';
export const contextKinds=['reset','pref','transfer','calendar','lore','wlore','reference','wref','review','study','media'];
type Value=Record<string,unknown>;
// Old desktops allowed a full-day window, zero events and higher quotas.
function sharedPolicy(p:ContactPolicy|undefined,limit:number){
  if(!p)return;
  const compatible={...p,limit:Math.min(limit,p.limit)};
  if(p.start===p.end && (p.startMinute??0)===(p.endMinute??0))
    Object.assign(compatible,{start:0,startMinute:0,end:23,endMinute:59});
  if(p.eventLimit===0)Object.assign(compatible,{lifeEvents:false,eventLimit:1});
  return compatible;
}
export function commonPrefs(s:Workspace):Record<string,unknown>{
  const cfg=s.companion??defaultCompanion();
  const social={roleMin:cfg.roleMin,roleMax:cfg.roleMax,userMin:cfg.userMin,userMax:cfg.userMax,welcomeMin:cfg.welcomeMin,welcomeMax:cfg.welcomeMax,window:cfg.window,chance:cfg.chance};
  return {social,displayName:s.profile.name,linked:s.carryStoryContext,modeHints:s.reviewSettings?.mode!==false,theme:s.theme,intensity:cfg.intensity??'pro',online:cfg.enabled,background:cfg.background,
    stage:s.stageReading&&readStagePrefs(s.stageReading),onlinePolicy:sharedPolicy(cfg.defaults,200),offlinePolicy:sharedPolicy(cfg.offline,100)};
}
export function trackPrefChanges(s:Workspace,before:Record<string,unknown>){
  const after=commonPrefs(s);
  s.sharedPrefKeys=[...new Set([...(s.sharedPrefKeys??[]),...Object.keys(after).filter(k=>JSON.stringify(before[k])!==JSON.stringify(after[k]))])];
}
export function contextRows(s:Workspace){
  const rows:{key:string;value:Value}[]=[];
  const add=(kind:string,scope:string,items?:({id:string}&Value)[])=>{
    for(const value of items??[])rows.push({key:[kind,scope,value.id].join('/'),value:{...value}});
  };
  const defaults=commonPrefs({...s,profile:{...s.profile,name:'我'},carryStoryContext:true,reviewSettings:undefined,companion:defaultCompanion(),theme:'system',stageReading:undefined});
  for(const [id,v] of Object.entries(commonPrefs(s)))if(v!==undefined && (s.sharedPrefKeys?.includes(id)||JSON.stringify(v)!==JSON.stringify(defaults[id])))
    rows.push({key:'pref/base/'+id,value:{id,v}});
  for(const r of s.conversations){
    const manual=r.memoryBehavior;
    if(manual || s.reviewSettings?.autoMemory===false || s.reviewSettings?.compactContext===false || s.reviewSettings?.compactMemory===false)
      rows.push({key:'pref/'+r.id+'/actorMemory',value:{id:'actorMemory',...(manual??{learning:true,autoSave:s.reviewSettings?.autoMemory!==false,compactContext:s.reviewSettings?.compactContext!==false,compactMemory:s.reviewSettings?.compactMemory!==false})}});
    if(r.contextResetAt)rows.push({key:'reset/'+r.id+'/history',value:{id:'history',at:r.contextResetAt}});
    const cfg=s.companion,actor=cfg?.actors[r.id],offline=cfg?.offlineActors?.[r.id];
    if(actor?.posts!==undefined)rows.push({key:'pref/'+r.id+'/actorPosts',value:{id:'actorPosts',v:actor.posts}});
    if(actor?.custom||actor?.enabled!==undefined||r.sharedOnline)
      rows.push({key:'pref/'+r.id+'/actorOnline',value:{id:'actorOnline',enabled:actor?.enabled!==false,custom:sharedPolicy(actor?.custom,200)??null}});
    if(offline||r.sharedOffline)rows.push({key:'pref/'+r.id+'/actorOffline',value:{id:'actorOffline',custom:sharedPolicy(offline,100)??null}});
  }
  add('transfer','base',Object.values(s.transferMessages??{}));
  const cfg=s.companion;if(cfg?.birthday!==undefined||cfg?.festivalGreetingByIntensity)rows.push({key:'calendar/base/profile',value:{id:'profile',birthday:cfg.birthday??'',festivalGreetingByIntensity:cfg.festivalGreetingByIntensity??{}}});
  for(const w of s.worlds){
    add('wlore',w.id,w.lore);
    add('media',w.id,w.previews?.filter(p=>previewTarget(s,w,p)));
    add('study',w.id,w.studyTurns);
    for(const f of w.library??[]){
      const {role,...doc}=f;
      if(!role||s.conversations.some(r=>r.id===role&&r.world===w.id))add(role?'reference':'wref',role??w.id,[doc]);
    }
  }
  for(const r of s.conversations){add('lore',r.id,r.lore);add('review',r.id,r.reviews);}
  return rows;
}
export function applyContext(s:Workspace,key:string,value:Value|null){
  const [kind,scope,id]=key.split('/');
  if(!kind||!scope||!id||value&&value.id!==id)return false;
  if(kind==='reset'){
    if(id!=='history')return false;
    if(!value)return true;
    const role=s.conversations.find(r=>r.id===scope),at=value.at;
    if(!role||typeof at!=='number'||!Number.isSafeInteger(at)||at<=0)return false;
    if(at>(role.contextResetAt??0)){role.contextResetAt=at;role.reviewedEvidence=[];if(!role.messages.some(m=>m.at>at))delete role.stageRoute;}
    return true;
  }
  if(kind==='pref'){
    if(scope!=='base'){
      const role=s.conversations.find(r=>r.id===scope);if(!role)return !value;
      if(id==='actorPosts'){
        if(value && typeof value.v!=='boolean')return false;
        const cfg=s.companion??=defaultCompanion(),actor=cfg.actors[scope]??={};
        if(value)actor.posts=value.v as boolean;else delete actor.posts;
        return true;
      }
      if(id==='actorMemory'){
        if(!value){delete role.memoryBehavior;return true;}
        const {learning,autoSave,compactContext,compactMemory}=value;
        if(typeof learning!=='boolean'||typeof autoSave!=='boolean'||typeof compactContext!=='boolean'||typeof compactMemory!=='boolean')return false;
        role.memoryBehavior={learning,autoSave,compactContext,compactMemory};return true;
      }
      if(id!=='actorOnline' &&id!=='actorOffline')return false;
      const custom=value?.custom;
      if(custom!=null && (!isObject(custom)||!policyValid(custom as ContactPolicy)))return false;
      const cfg=s.companion??=defaultCompanion();
      if(id==='actorOnline'){
        const a=cfg.actors[scope]??={};role.sharedOnline=true;a.enabled=value?.enabled!==false;
        if(custom)a.custom=custom as ContactPolicy;else delete a.custom;
      }else{
        role.sharedOffline=true;const policies=cfg.offlineActors??={};
        if(custom)policies[scope]=custom as ContactPolicy;else delete policies[scope];
      }
      return true;
    }
    if(!value)return true;
    const v=value.v,c=s.companion??=defaultCompanion();
    if(id==='social'&&isObject(v)){
      const next={...c};for(const k of ['roleMin','roleMax','userMin','userMax','welcomeMin','welcomeMax','window','chance'] as const){
        if(typeof v[k]!=='number')return false;next[k]=v[k] as number;
      }
      if(!configValid(next))return false;
      s.companion=next;
    }else if(id==='displayName' && typeof v==='string' && v.trim() && v.length<=32)s.profile.name=v.trim();
    else if(id==='theme' &&(v==='light'||v==='dark'||v==='system'))s.theme=v;
    else if(id==='intensity'&&(v==='base'||v==='plus'||v==='pro'))c.intensity=v;
    else if(id==='linked'&&typeof v==='boolean')s.carryStoryContext=v;
    else if(id==='modeHints'&&typeof v==='boolean')(s.reviewSettings??={facts:true,mode:true}).mode=v;
    else if(id==='online'&&typeof v==='boolean')c.enabled=v;
    else if(id==='background'&&typeof v==='boolean')c.background=v;
    else if(id==='stage'&&isObject(v))s.stageReading=readStagePrefs(v);
    else if((id==='onlinePolicy'||id==='offlinePolicy')&&isObject(v)&&policyValid(v as ContactPolicy)){
      if(id==='onlinePolicy')c.defaults=v as ContactPolicy;else c.offline=v as ContactPolicy;
    }else return false;
    if(!s.sharedPrefKeys?.includes(id))(s.sharedPrefKeys??=[]).push(id);
    return true;
  }
  if(kind==='transfer'){
    if(scope!=='base'||value&&(typeof value.text!=='string'||value.text.length>32000||!Number.isSafeInteger(value.at)))return false;
    const inbox=s.transferMessages??={};if(value)inbox[id]={id,text:String(value.text),at:Number(value.at),cleared:value.cleared===true};else delete inbox[id];return true
  }
  if(kind==='calendar'){
    if(scope!=='base'||id!=='profile')return false;
    if(!value){if(s.companion){delete s.companion.birthday;delete s.companion.festivalGreetingByIntensity;}return true;}
    if(typeof value.birthday!=='string'||!isObject(value.festivalGreetingByIntensity))return false;
    const b=value.birthday.trim();
    if(b){
      const m=/^(0[1-9]|1[0-2])-(0[1-9]|[12][0-9]|3[01])$/.exec(b);
      if(!m||Number(m[2])>new Date(2024,Number(m[1]),0).getDate())return false;
    }
    Object.assign(s.companion??=defaultCompanion(),{birthday:b,festivalGreetingByIntensity:value.festivalGreetingByIntensity});return true
  }
  const role=s.conversations.find(r=>r.id===scope);
  const world=s.worlds.find(w=>w.id===(kind==='wlore'||kind==='wref'||kind==='study'||kind==='media'?scope:role?.world));
  if(!world)return !value;
  if(kind==='media'){
    if(value&&!validPreview(value))return false;
    const prior=world.previews?.find(p=>p.id===id),local=world.previewLocal?.[id];
    if(prior&&local){
      const target=previewTarget(s,world,prior);
      if(!value){
        if(prior.slot==='avatar'&&target&&'avatar' in target &&
           !(prior.owner==='local-user'&&s.worlds.some(w=>w!==world&&w.previews?.some(p=>p.slot==='avatar'&&p.owner==='local-user'))))target.avatar='';
        if(prior.slot==='cover'&&target&&'coverKey' in target)delete target.coverKey;
        if(prior.slot==='sticker'&&!s.worlds.some(w=>w!==world&&Object.values(w.previewLocal??{}).includes(local))){
          s.stickers=s.stickers?.filter(key=>key!==local);if(s.stickerNames)delete s.stickerNames[local];
        }
      }else if(prior.url===value.url&&prior.slot==='sticker'){
        (s.stickerNames??={})[local]=String(value.label||'表情');
      }
    }
    world.previews=(world.previews??[]).filter(p=>p.id!==id);
    if(value)world.previews.push(value as Preview);
    if(world.previewLocal&&(!prior||prior.url!==value?.url))delete world.previewLocal[id];
  }else if(kind==='study'){
    if(value&&!validStudy(value))return false;
    world.studyTurns=(world.studyTurns??[]).filter(t=>t.id!==id);
    if(value)world.studyTurns.push(value as SharedStudyTurn);
  }else if(kind==='reference'||kind==='wref'){
    if(value&&!validReference(value))return false;
    const actor=kind==='reference'?scope:undefined;
    world.library=(world.library??[]).filter(f=>f.id!==id||f.role!==actor);
    if(value&&validReference(value))world.library.push({...value,role:actor});
  }else if(kind==='review'){
    if(!role || value&&!validReview(value))return false;
    role.reviews=(role.reviews??[]).filter(r=>r.id!==id);
    if(validReview(value))role.reviews.push(value);
  }else{
    const target=kind==='wlore'?world:role;
    if(!target||value&&!validLore(value))return false;
    target.lore=(target.lore??[]).filter(r=>r.id!==id);
    if(isObject(value)&&validLore(value)){
      target.lore.push(value);
    }
  }
  return true;
}
