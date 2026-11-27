export type ChatPhoto = { id: string; sticker?: boolean; offset?:number };
import type { Workspace } from './model';
const valid = /^[a-f0-9]{64}$/;
let opened: Promise<IDBDatabase> | undefined;
function database() {
  return opened ??= new Promise<IDBDatabase>((resolve,reject) => {
    const request = indexedDB.open('kivotos-chat-images',1);
    request.onupgradeneeded = () => request.result.createObjectStore('photos');
    request.onerror = () => { opened = undefined; reject(request.error); };
    request.onsuccess = () => resolve(request.result);
  });
}
export async function photoData(id: string): Promise<string> {
  if (!valid.test(id)) return '';
  const db = await database();
  return new Promise((resolve,reject) => {
    const r = db.transaction('photos').objectStore('photos').get(id);
    r.onsuccess = () => resolve(typeof r.result === 'string' ? r.result : '');
    r.onerror = () => reject(r.error);
  });
}
export async function storePhoto(file: File, transparent=false): Promise<string> {
  if (file.size > 12*1024*1024 || !['image/png','image/jpeg','image/webp','image/gif'].includes(file.type)) throw Error('请选择 12 MiB 以内的 PNG、JPEG、WebP 或 GIF。');
  const bitmap = await createImageBitmap(file,{resizeQuality:'high'});
  const scale = Math.min(1,1024 / Math.max(bitmap.width,bitmap.height));
  const canvas = document.createElement('canvas');
  canvas.width = Math.max(1,Math.round(bitmap.width*scale)); canvas.height = Math.max(1,Math.round(bitmap.height*scale));
  try {
    const ctx = canvas.getContext('2d');
    if(!ctx) throw Error('无法处理图片。');
    if(!transparent){ctx.fillStyle = '#fff';ctx.fillRect(0,0,canvas.width,canvas.height);}ctx.drawImage(bitmap,0,0,canvas.width,canvas.height);
  } finally { bitmap.close(); }
  const url = canvas.toDataURL(transparent?'image/webp':'image/jpeg',0.8);
  if (url.length > 1700000 || !/^data:image\/(jpeg|webp);base64,/.test(url)) throw Error('图片转换失败或过大。');
  const digest = await crypto.subtle.digest('SHA-256',new TextEncoder().encode(url));
  const id = Array.from(new Uint8Array(digest),b=>b.toString(16).padStart(2,'0')).join('');
  const db = await database();
  await new Promise<void>((resolve,reject) => {
    const tx = db.transaction('photos','readwrite');
    tx.oncomplete = () => resolve(); tx.onabort = tx.onerror = () => reject(tx.error ?? Error('图片保存失败。'));
    tx.objectStore('photos').put(url,id);
  });
  return id;
}

function referenced(work:Workspace) {
  const keys=new Set<string>(work.stickers??[]);
  for(const p of work.posts)if(p.photoKey)keys.add(p.photoKey);
  for(const r of work.conversations){
    for(const id of Object.values(r.stagePortraits??{}))keys.add(id);
    if(r.coverKey)keys.add(r.coverKey);
    for(const m of r.messages)if(!m.revoked && m.photoKey)keys.add(m.photoKey);
  }
  for(const d of Object.values(work.photoDrafts??{}))if(d)keys.add(d.id);
  return keys;
}
export async function backupPhotos(work:Workspace) {
  const photos:Record<string,string>={};let bytes=0;
  for(const id of referenced(work)){
    const url=await photoData(id);
    bytes+=url.length;
    if(bytes>64*1024*1024)throw Error('备份中的聊天图片超过 64 MiB。');
    if(url)photos[id]=url;
  }
  return photos;
}
export async function restorePhotos(work:Workspace,raw:unknown){
  if(raw===undefined)return;
  if(!raw || typeof raw!=='object'||Array.isArray(raw))throw Error('图片备份无效。');
  const allowed=referenced(work),rows=Object.entries(raw);
  for(const [id,url] of rows){
    if(!allowed.has(id)||!valid.test(id)||typeof url!=='string'||url.length>1700000||
      !/^data:image\/(?:jpeg;base64,\/9j\/|webp;base64,UklGR)[A-Za-z0-9+/]+=*$/.test(url))throw Error('备份中包含无效图片。');
    const digest=await crypto.subtle.digest('SHA-256',new TextEncoder().encode(url));
    if(Array.from(new Uint8Array(digest),b=>b.toString(16).padStart(2,'0')).join('')!==id)throw Error('备份图片校验失败。');
  }
  if(!rows.length)return;
  const db=await database();
  await new Promise<void>((resolve,reject)=>{
    const tx=db.transaction('photos','readwrite');tx.oncomplete=()=>resolve();
    tx.onerror=tx.onabort=()=>reject(tx.error??Error('恢复图片失败。'));
    for(const [id,url] of rows)tx.objectStore('photos').put(url,id);
  });
}
