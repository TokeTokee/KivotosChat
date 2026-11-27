import {invoke,convertFileSrc,isTauri} from '@tauri-apps/api/core';
import {computed,shallowRef,ref} from 'vue';
import {unpackBounded} from './boundedZip';
import {strFromU8} from 'fflate';
import type {Role} from './model';

export type Costume={name:string;moods:Record<string,string>;focusX?:number;focusY?:number};
export type Preset={id:string;name:string;outfits:Costume[]};
export type Media={name:string;file:string;kind:'background'|'music'|'sound';tags:string[]};
export type Manifest={format:number;revision?:number;id:string;title:string;characters:Preset[];shared:Media[]};
type Library={token?:string;manifest:Manifest;urls:Record<string,string>};
const builtin=Object.values(import.meta.glob<Manifest>('../public/stage-library/manifest*.json',{import:'default',eager:true}))[0];
const base:Library={manifest:builtin??{format:1,id:'',title:'',characters:[],shared:[]},urls:{}};
const libraries=shallowRef<Library[]>(builtin?[base]:[]);
const validId=/^[a-z0-9][a-z0-9_-]{0,59}$/;
const mediaPath=/^(?:[\w-]+\/)*[\w-]+\.(?:webp|png|jpe?g|ogg|mp3|wav)$/i;
const imagePath=/\.(webp|png|jpe?g)$/i;
export const presets=computed(()=>libraries.value.flatMap(lib=>lib.manifest.characters.map(c=>({...c,key:lib.manifest.id+'/'+c.id,lib}))));
export const media=computed(()=>libraries.value.flatMap(lib=>lib.manifest.shared.map(m=>({...m,key:lib.manifest.id+'/'+m.file,src:url(lib,m.file)}))));
function url(lib:Library,path:string){return lib===base?'/stage-library/'+path:lib.urls[path]??'';}
export function bound(role:Role|undefined){
  if(!role)return;
  return role.stagePreset?presets.value.find(c=>c.key===role.stagePreset):presets.value.find(c=>role.name.split(/[（(]/)[0]?.trim()===c.name);
}
export function portrait(role:Role|undefined,mood:string){
  const c=bound(role);if(!c)return '';
  const outfit=c.outfits[role?.stageOutfit??0]??c.outfits[0];
  const file=outfit?.moods[mood]??outfit?.moods.calm;
  return file?url(c.lib,file):'';
}
const dbPromise=()=>new Promise<IDBDatabase>((resolve,reject)=>{const r=indexedDB.open('kivotos-stage-packs',1);r.onupgradeneeded=()=>r.result.createObjectStore('packs');r.onsuccess=()=>resolve(r.result);r.onerror=()=>reject(r.error);});
function validate(m:Manifest,exists:(path:string)=>boolean){
  if(m.format!==1||!validId.test(m.id)||!m.title?.trim()||!Array.isArray(m.characters)||!Array.isArray(m.shared)||m.characters.length>1500||m.shared.length>4500)throw Error('素材包清单无效');
  const paths=new Set<string>(), ids=new Set<string>();
  function check(file:string,image:boolean){if(!mediaPath.test(file)||imagePath.test(file)!==image||!exists(file))throw Error('素材文件缺失或类型不匹配：'+file);paths.add(file);}
  for(const c of m.characters){
    if(!validId.test(c.id)||ids.has(c.id)||!c.name?.trim()||!Array.isArray(c.outfits)||!c.outfits.length||c.outfits.length>64)throw Error('角色预设无效');
    ids.add(c.id);
    for(const o of c.outfits){if(!o.name||!o.moods?.calm)throw Error('服装缺少默认立绘');for(const f of Object.values(o.moods))check(f,true);}
  }
  for(const a of m.shared){if(!a.name||!['background','music','sound'].includes(a.kind)||!Array.isArray(a.tags)||!a.tags.every(t=>typeof t==='string'))throw Error('通用素材无效');check(a.file,a.kind==='background');}
  return paths;
}
type NativePack={manifest:Manifest;directory:string;token:string;paths?:string[]};
function nativeLibrary(p:NativePack,exists:(path:string)=>boolean){
  const urls:Record<string,string>={};
  for(const path of validate(p.manifest,exists))urls[path]=convertFileSrc(p.directory+'/'+path);
  return {manifest:p.manifest,urls,token:p.token};
}
export async function pickPack(){
  const p=await invoke<NativePack|null>('pick_stage_pack');
  if(!p)return;
  try{
    const paths=new Set(p.paths);
    return {lib:nativeLibrary(p,path=>paths.has(path)),token:p.token};
  }catch(e){await invoke('finish_stage_pack',{token:p.token,install:false});throw e;}
}
export async function finishPack(p:NonNullable<Awaited<ReturnType<typeof pickPack>>>,save:boolean){
  if(save)await loadPacks();
  await invoke('finish_stage_pack',{token:p.token,install:save});
  if(save)install(p.lib);
}
export function unpack(data:Uint8Array):Library{
  if(data.byteLength>64*1024*1024)throw Error('单个素材包限 64 MiB');
  const files=unpackBounded(data,12*1024*1024,95*1024*1024,1200,path=>path==='manifest.json'||mediaPath.test(path));
  if(!files['manifest.json'])throw Error('缺少 manifest.json');
  const m=JSON.parse(strFromU8(files['manifest.json'])) as Manifest;
  const paths=validate(m,f=>Boolean(files[f]?.length));
  const urls:Record<string,string>={};
  for(const path of paths){const ext=path.split('.').pop()!.toLowerCase(),mime=imagePath.test(path)?'image/'+(ext==='jpg'?'jpeg':ext):'audio/'+(ext==='mp3'?'mpeg':ext);
    urls[path]=URL.createObjectURL(new Blob([new Uint8Array(files[path]!)],{type:mime}));}
  return {manifest:m,urls};
}
export function dispose(lib:Library){Object.values(lib.urls).forEach(URL.revokeObjectURL);}
function install(lib:Library){if(base.manifest.id===lib.manifest.id && (base.manifest.revision??1)>(lib.manifest.revision??1)){dispose(lib);return;}const old=libraries.value.find(l=>l.manifest.id===lib.manifest.id);libraries.value=[...libraries.value.filter(l=>l!==old),lib];if(old&&old!==base)dispose(old);}
let loading:Promise<void>|undefined;
export function loadPacks(){return loading??= (async()=>{const db=await dbPromise();try{
  const buffers=await new Promise<ArrayBuffer[]>((resolve,reject)=>{const r=db.transaction('packs').objectStore('packs').getAll();r.onsuccess=()=>resolve(r.result);r.onerror=()=>reject(r.error);});
  for(const b of buffers){try{install(unpack(new Uint8Array(b)));}catch{/* A damaged extra pack does not hide the built-in library. */}}
}finally{db.close();}
  if(isTauri())for(const p of await invoke<NativePack[]>('stage_pack_catalog')){
    try{install(nativeLibrary(p,()=>true));}catch{/* Skip individually damaged manifests. */}
  }
})();}

export async function commitPack(lib:Library,data:ArrayBuffer){await loadPacks();const db=await dbPromise();try{
  await new Promise<void>((resolve,reject)=>{const tx=db.transaction('packs','readwrite');tx.oncomplete=()=>resolve();tx.onabort=()=>reject(tx.error);tx.objectStore('packs').put(data,lib.manifest.id);});
  install(lib);
}finally{db.close();}}
const revision=ref(0);
export function design(room:string,place:string,kind:Media['kind']){void revision.value;return localStorage.getItem('stage-design/'+JSON.stringify([room,kind==='background'?place:'',kind]))??'';}
export function setDesign(room:string,place:string,kind:Media['kind'],value:string){localStorage.setItem('stage-design/'+JSON.stringify([room,kind==='background'?place:'',kind]),value);revision.value++;}
export function resolveMedia(room:string,place:string,kind:Media['kind']){
 const key=design(room,place,kind);
 if(key||kind!=='background')return media.value.find(m=>m.kind===kind&&m.key===key);
 let match:typeof media.value[number]|undefined,best=0;const scene=place.toLowerCase();
 for(const m of media.value)if(m.kind===kind)for(const tag of m.tags)if(tag.length>best&&scene.includes(tag.toLowerCase())){best=tag.length;match=m;}
 return match;
}
void loadPacks().catch(()=>{loading=undefined;});

export async function syncPackCatalog(){
  await loadPacks();
  return libraries.value.map(l=>({id:l.manifest.id,edition:l.manifest.revision??1,token:l.token,title:l.manifest.title}));
}
export async function installSyncedPack(id:string,pack:string,edition:number){
  const p=await invoke<NativePack>('stage_sync_preview',{id});
  try{
    if(p.manifest.id!==pack||(p.manifest.revision??1)!==edition)throw Error('素材包内容与同步清单不符');
    const paths=new Set(p.paths),lib=nativeLibrary(p,path=>paths.has(path));
    const existing=(await syncPackCatalog()).find(l=>l.id===pack);
    await finishPack({lib,token:p.token},!existing||existing.edition<edition);
  }catch(error){await invoke('finish_stage_pack',{token:p.token,install:false}).catch(()=>undefined);throw error;}
}
