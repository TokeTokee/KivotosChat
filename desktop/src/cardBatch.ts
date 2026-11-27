import {unpackBounded} from './boundedZip.ts';
import {characterCardText} from './cardContainer.ts';
import {readCharacterCard} from './docText.ts';
import {readLoreBook} from './conversationReview.ts';
import {newRole,makeId,toneFor,type Role} from './model.ts';
import {desktopRoleId} from './companion.ts';

export async function applyCard(file:File,row:Role,user:string){
  const raw=await characterCardText(file);
  const card=readCharacterCard(raw);
  const source=JSON.parse(raw);
  const fields=source.data??source;
  if(!['description','personality','scenario','mes_example','first_mes'].some(k=>k in fields))
    throw Error('文件缺少角色卡字段');
  const lore=fields.character_book?readLoreBook(fields.character_book):undefined;
  const render=(s:string)=>s.replace(/\{\{(char|user)\}\}/gi,(_,token:string)=>token.toLowerCase()==='char'?card.name:user);
  Object.assign(row,card,{persona:render(card.persona),greeting:render(card.greeting),kind:'role',members:[]});
  if(lore)row.lore=lore;
}
export type CardPage={file:string;role:Role};
export async function prepareCards(files:File[],world:string,user:string,progress:(n:number)=>boolean){
  const pages:CardPage[]=[],issues:string[]=[];
  async function parse(file:File,path:string){
    const role=newRole(world,'');
    await applyCard(file,role,user);
    const page={file:path,role};pages.push(page);return page;
  }
  for(const [index,file] of files.entries()){
    if(!progress(index))break;
    try{
      if(!/\.zip$/i.test(file.name)){await parse(file,file.name);continue}
      if(file.size>128*1024*1024)throw Error('ZIP 超过 128 MiB');
      const contents=unpackBounded(new Uint8Array(await file.arrayBuffer()),16*1024*1024,128*1024*1024,600,path=>{
        if(/(^\/|\\|^[A-Za-z]:|(?:^|\/)\.\.(?:\/|$))/.test(path))throw Error('压缩包路径无效');
        return !path.split('/').includes('__MACOSX') && /\.(json|png|jpe?g|webp|txt)$/i.test(path)
      });
      const directories=new Map<string,string[]>();
      for(const path of Object.keys(contents)){const dir=path.slice(0,path.lastIndexOf('/')+1);const group=directories.get(dir)??[];group.push(path);directories.set(dir,group)}
      for(const group of directories.values()){
        const parsed:CardPage[]=[],pictures:string[]=[];
        for(const path of group){
          const bytes=contents[path]!;
          if(/\.(json|png)$/i.test(path)){
            try{parsed.push(await parse(new File([new Uint8Array(bytes)],path),path))}
            catch(e){if(/\.png$/i.test(path)&&String(e).includes('没有内嵌'))pictures.push(path);else issues.push(path+' · '+String(e))}
          }else if(!/\.txt$/i.test(path))pictures.push(path)
        }
        for(const page of parsed){
          const stem=page.file.replace(/\.[^.]+$/,'').toLowerCase();
          const picture=pictures.find(p=>p.replace(/\.[^.]+$/,'').toLowerCase()===stem)??(parsed.length===1?pictures[0]:undefined);
          const txt=group.find(p=>[stem+'.txt',stem+'.简介.txt'].includes(p.toLowerCase()))??(parsed.length===1?group.find(p=>/(?:^|\/)(简介|签名|bio|signature)\.txt$/i.test(p)):undefined);
          if(txt)page.role.bio=new TextDecoder().decode(contents[txt]!.subarray(0,8192)).trim().slice(0,1200);
          if(picture)try{page.role.avatar=await zipAvatar(contents[picture]!)}catch{issues.push(picture+' · 头像无法解码')}
        }
      }
    }catch(e){issues.push(file.name+' · '+(e instanceof Error?e.message:String(e)))}
  }
  return {pages,issues};
}
async function zipAvatar(bytes:Uint8Array){
  const bitmap=await createImageBitmap(new Blob([new Uint8Array(bytes)]),{resizeWidth:256,resizeQuality:'high'});
  try{
    const canvas=new OffscreenCanvas(192,192),ctx=canvas.getContext('2d')!;
    const side=Math.min(bitmap.width,bitmap.height);
    ctx.drawImage(bitmap,(bitmap.width-side)/2,(bitmap.height-side)/2,side,side,0,0,192,192);
    const blob=await canvas.convertToBlob({type:'image/jpeg',quality:.84});
    return 'data:image/jpeg;base64,'+btoa(Array.from(new Uint8Array(await blob.arrayBuffer()),n=>String.fromCharCode(n)).join(''))
  }finally{bitmap.close()}
}
export function invalidCard(pages:CardPage[]){
  return pages.findIndex(({role:r})=>!r.name.trim() || r.name.trim().length>80 || r.persona.length>16000 || r.greeting.length>1000 || r.bio.length>1200 || r.notes.length>10000 || (r.signature?.length??0)>100);
}
export function finalizedCards(pages:CardPage[]){
  return pages.map(({role})=>{
    const name=role.name.trim(),text=role.greeting.trim();
    return {...role,id:desktopRoleId(),name,tone:toneFor(name),messages:text?[{id:makeId(),mode:'dialogue' as const,mine:false,text,at:Date.now()}]:[]};
  });
}
