import {isId,type Role,type Workspace,type World} from './model.ts';
import type {Selection} from './syncScope.ts';
import {photoData,restorePhotos} from './chatImages.ts';
export type Preview={id:string;slot:'avatar'|'cover'|'message'|'post'|'sticker';owner:string;item:string;label:string;url:string};
export function validPreview(x:Record<string,unknown>):boolean {
  return isId(x.id)&&isId(x.owner)&&isId(x.item)&&['avatar','cover','message','post','sticker'].includes(String(x.slot))&&
    typeof x.label==='string'&&x.label.length<=60&&typeof x.url==='string'&&x.url.length<=44000&&/^data:image\/(?:jpeg;base64,\/9j\/|webp;base64,UklGR)[a-zA-Z0-9+/]+=*$/.test(x.url);
}
const digest=async(text:string)=>Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(text))),b=>b.toString(16).padStart(2,'0')).join('');
export function previewTarget(work:Workspace,w:World,p:Preview){
  const r=work.conversations.find(r=>r.world===w.id&&r.id===p.owner);
  if(p.slot==='avatar'&&p.owner==='local-user'&&p.item===p.owner)return work.profile;
  if(p.slot==='avatar'||p.slot==='cover')return r&&p.item===r.id?r:undefined;
  if(p.slot==='message')return r?.messages.find(m=>m.id===p.item&&!m.revoked&&!m.failed);
  if(p.slot==='post')return work.posts.find(x=>x.world===w.id&&x.author===p.owner&&x.id===p.item);
  return p.owner==='local-user'?work:undefined;
}
async function thumb(url:string,preserveAlpha=false){
  const img=new Image();img.src=url;await img.decode();
  const scale=Math.min(1,192/Math.max(img.naturalWidth,img.naturalHeight));
  const canvas=document.createElement('canvas');canvas.width=Math.max(1,Math.round(img.naturalWidth*scale));canvas.height=Math.max(1,Math.round(img.naturalHeight*scale));
  const ctx=canvas.getContext('2d');if(!ctx)throw Error('无法生成预览');
  if(preserveAlpha){
    ctx.drawImage(img,0,0,canvas.width,canvas.height);
    const webp=canvas.toDataURL('image/webp',0.8);
    if(webp.startsWith('data:image/webp;base64,UklGR')&&webp.length<=44000)return webp;
    ctx.clearRect(0,0,canvas.width,canvas.height);
  }
  ctx.fillStyle='white';ctx.fillRect(0,0,canvas.width,canvas.height);ctx.drawImage(img,0,0,canvas.width,canvas.height);
  const result=canvas.toDataURL('image/jpeg',0.72);if(result.length>44000)throw Error('缩略图超过大小上限');return result;
}
export async function collectPreviews(work:Workspace,w:World,selection?:Selection,library=true){
  const before=w.previews??[],result:Preview[]=[],seen=new Set<string>();let size=0;
  async function add(slot:Preview['slot'],owner:string,item:string,source:string,label=''){
    if(!source)return;
    const prev=slot==='sticker'?before.find(x=>x.slot==='sticker'&&(x.item===source||w.previewLocal?.[x.id]===source)):before.find(x=>x.slot===slot&&x.owner===owner&&x.item===item);
    const src=source.startsWith('data:')?await digest(source):source;
    const url=prev&&w.previewLocal?.[prev.id]===src?prev.url:await (async()=>{const original=source.startsWith('data:')?source:await photoData(source);return original?thumb(original,slot==='sticker'||slot==='message'):'';})();
    if(!url)return;
    if(slot==='sticker')item=prev?.item??await digest(url);
    const id=await digest([slot,owner,item].join('/'));
    if(seen.has(id))return;seen.add(id);size+=url.length;
    if(size>16*1024*1024)throw Error('本世界线缩略图超过 16 MiB，请按文件卡传送图片。');
    result.push({id,slot,owner,item,label:label.slice(0,60),url});(w.previewLocal??={})[id]=src;
  }
  const profiles=!selection||selection.groups.includes('profile');
  const selected=(owner:string)=>!selection?.roles||selection.roles.includes(owner);
  const stickers=library&&(!selection||selection.groups.includes('context'));
  if(selection)for(const p of before){
    if((p.slot==='avatar'||p.slot==='cover')?profiles&&(selected(p.owner)||library&&p.owner==='local-user'):p.slot==='sticker'&&stickers)continue;
    result.push(p);seen.add(p.id);size+=p.url.length;
  }
  if(library&&profiles)await add('avatar','local-user','local-user',work.profile.avatar);
  for(const r of work.conversations.filter(r=>r.world===w.id&&selected(r.id))){
    if(!profiles)continue;
    await add('avatar',r.id,r.id,r.avatar);await add('cover',r.id,r.id,r.coverKey??'');
    if(!selection)for(const m of r.messages)if(!m.revoked&&!m.failed&&m.photoKey)await add('message',r.id,m.id,m.photoKey);
  }
  if(!selection)for(const p of work.posts)if(p.world===w.id&&p.photoKey)await add('post',p.author,p.id,p.photoKey);
  if(stickers)for(const key of work.stickers??[])await add('sticker','local-user',key,key,work.stickerNames?.[key]??'表情');
  w.previews=result;return result.length;
}
export async function installPreviews(work:Workspace){
  const photos:Record<string,string>={};
  for(const w of work.worlds){

    for(const p of w.previews??[]){
      if(!validPreview(p))throw Error('图片预览记录损坏');
      const obj=previewTarget(work,w,p);if(!obj)continue;
      if(w.previewLocal?.[p.id])continue;
      const key=await digest(p.url);
      if(p.slot==='avatar'&&'avatar' in obj)obj.avatar=p.url;
      else if(p.slot==='cover'&&'kind' in obj){(obj as Role).coverKey=key;photos[key]=p.url;}
      else if((p.slot==='message'||p.slot==='post')&&'text' in obj){obj.photoKey=key;photos[key]=p.url;}
      else if(p.slot==='sticker'){work.stickers=[...new Set([...(work.stickers??[]),key])];(work.stickerNames??={})[key]=p.label||'表情';photos[key]=p.url;}
      (w.previewLocal??={})[p.id]=key;
    }
  }
  if(Object.keys(photos).length)await restorePhotos(work,photos);
}

