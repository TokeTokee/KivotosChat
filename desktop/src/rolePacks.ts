import {unpackBounded} from './boundedZip';
import {strFromU8} from 'fflate';
import {readCharacterCard} from './docText';
import {readLoreBook} from './conversationReview';
export type RoleEntry={id:string;card:ReturnType<typeof readCharacterCard>;bio:string;avatar:string;stagePreset:string;lore?:ReturnType<typeof readLoreBook>};
const idPattern=/^[a-z0-9][a-z0-9_-]{0,59}$/;
export async function rolePackId(pack:string,entry:string,world:string){
  const hash=await crypto.subtle.digest('SHA-256',new TextEncoder().encode(JSON.stringify([pack,entry,world])));
  const s=Array.from(new Uint8Array(hash).slice(0,16),x=>x.toString(16).padStart(2,'0')).join('');
  return [s.slice(0,8),s.slice(8,12),s.slice(12,16),s.slice(16,20),s.slice(20)].join('-');
}
export async function readRolePack(file:File){
  if(file.size>64*1024*1024)throw Error('角色包最大为 64 MiB');
  const files=unpackBounded(new Uint8Array(await file.arrayBuffer()),2*1024*1024,96*1024*1024,3000,path=>{
    if(!/^(manifest\.json|credits\.json|cards\/[\w-]+\.json|avatars\/[\w-]+\.(webp|png|jpe?g))$/i.test(path))throw Error('无效的角色包路径：'+path);
    return true;
  });
  const get=(path:string)=>{if(!Object.prototype.hasOwnProperty.call(files,path)||!files[path]?.length)throw Error('缺少文件：'+path);return files[path]!;};
  const m=JSON.parse(strFromU8(get('manifest.json')));
  if(m.format!==1||m.kind!=='kivotos-role-pack'||typeof m.id!=='string'||!idPattern.test(m.id)||typeof m.title!=='string'||!m.title.trim()||!Array.isArray(m.characters)||m.characters.length<1||m.characters.length>1000)throw Error('请选择带角色包清单的 ZIP');
  const entries:RoleEntry[]=[];const ids=new Set<string>();
  for(const row of m.characters){
    if(typeof row.id!=='string'||!idPattern.test(row.id)||ids.has(row.id)||!/^cards\/[\w-]+\.json$/i.test(row.card)||!/^avatars\/[\w-]+\.(webp|png|jpe?g)$/i.test(row.avatar)||typeof row.bio!=='string'||!row.bio.trim()||row.bio.length>300)throw Error('角色条目不完整：'+row.id);
    if(row.stagePreset && !(typeof row.stagePreset==='string'&&row.stagePreset.split('/').length===2&&row.stagePreset.split('/').every((x:string)=>idPattern.test(x))))throw Error('演出绑定编号无效：'+row.id);
    ids.add(row.id);
    const raw=strFromU8(get(row.card)),card=readCharacterCard(raw),root=JSON.parse(raw);
    const bytes=get(row.avatar),ext=row.avatar.split('.').pop().toLowerCase();
    const img=new Blob([new Uint8Array(bytes)],{type:'image/'+(ext==='jpg'?'jpeg':ext)});
    const bitmap=await createImageBitmap(img);
    let stored=img;
    try{
      if(bitmap.width>2048||bitmap.height>2048)throw Error(card.name+' 的头像超过 2048 像素');
      if(img.size>350000||Math.max(bitmap.width,bitmap.height)>512){
        const canvas=document.createElement('canvas'),scale=Math.min(1,512/Math.max(bitmap.width,bitmap.height));
        canvas.width=Math.max(1,Math.round(bitmap.width*scale));canvas.height=Math.max(1,Math.round(bitmap.height*scale));
        const ctx=canvas.getContext('2d');if(!ctx)throw Error('头像无法读取');
        ctx.drawImage(bitmap,0,0,canvas.width,canvas.height);
        stored=await new Promise<Blob>((ok,no)=>canvas.toBlob(blob=>blob?ok(blob):no(Error('头像无法保存')),'image/webp',0.89));
      }
    }finally{bitmap.close();}
    const avatar=await new Promise<string>((ok,no)=>{const r=new FileReader();r.onload=()=>ok(String(r.result));r.onerror=()=>no(r.error);r.readAsDataURL(stored);});
    const book=(root.data??root).character_book;
    entries.push({id:row.id,card,bio:row.bio.trim(),avatar,stagePreset:row.stagePreset??'',lore:book?readLoreBook(book):undefined});
  }
  return {id:m.id as string,title:m.title as string,entries};
}
