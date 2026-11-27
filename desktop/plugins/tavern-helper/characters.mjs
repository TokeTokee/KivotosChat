import {characterCardText} from '../../src/cardContainer.ts';
export function installCharacters(host,api,observe){
  const signal='kivotos:tavern-helper:contacts',cache=new Map();
  const owner=host.current.room.slice(0,host.current.room.lastIndexOf(':'));
  const source=host.script.messageId?host.current.rows.find(r=>r.id===host.script.messageId)?.text:host.script.content;
  const legacy=/\b(?:getCharData|getCharAvatarPath|RawCharacter|characters)\b|<script\b[^>]*\bsrc\s*=|\bimport\s*(?:\(|[^;]*?\bfrom\s*)["']https:/i.test(source??'');
  let list=[],epoch=0;
  const call=(op,args={})=>host.request('records',{kind:'characters.'+op,...args});
  function resolve(name='current'){
    if(name==='current')return list.find(r=>r.id===owner);
    const row=list.find(r=>r.id===name||r.id+'.png'===name);if(row)return row;
    const found=list.filter(r=>r.name===name||r.name+'.png'===name);
    if(found.length>1)throw Error('同名角色请使用角色 ID');return found[0];
  }
  async function refresh(){const seq=++epoch,current=await call('list');if(seq!==epoch)return;list=current.rows;
    const ids=new Set(list.map(r=>r.id));for(const id of cache.keys())if(!ids.has(id))cache.delete(id)}
  async function read(row){if(!row)throw Error('找不到角色卡');const record=await call('read',{id:row.id});cache.set(row.id,{data:record.data,avatar:record.avatar});return record}
  async function preload(){const batch=[...list];for(let i=0;i<batch.length;i+=4)await Promise.all(batch.slice(i,i+4).map(read))}
  observe(signal,async id=>{
    await refresh();if(id){const row=list.find(r=>r.id===id);if(row&&(legacy||cache.has(id)))await read(row)}
    else if(legacy)await preload();
  });
  const announce=id=>host.post('event',{name:signal,args:[id]});
  function view(r){const d=r.data;return {avatar:r.id+'.png',version:d.character_version??'',creator:d.creator??'',creator_notes:d.creator_notes??'',
    worldbook:d.extensions?.world??null,description:d.description??'',first_messages:[d.first_mes??'',...(d.alternate_greetings??[])],
    extensions:structuredClone({regex_scripts:[],tavern_helper:{scripts:[],variables:{}},...d.extensions})}}
  async function avatarData(blob){
    if(!(blob instanceof Blob))return undefined;if(blob.size>16*1024*1024)throw Error('图片超过 16 MiB');
    const bitmap=await createImageBitmap(blob);try{const ratio=Math.min(1,384/Math.max(bitmap.width,bitmap.height)),canvas=document.createElement('canvas');
      canvas.width=Math.max(1,Math.round(bitmap.width*ratio));canvas.height=Math.max(1,Math.round(bitmap.height*ratio));
      canvas.getContext('2d').drawImage(bitmap,0,0,canvas.width,canvas.height);return canvas.toDataURL('image/png');
    }finally{bitmap.close()}
  }
  async function write(old,name,patch={},raw){
    const d=raw?structuredClone(raw):{...old?.data,name:old?.name??name.replace(/\.png$/i,'')};
    for(const [from,to] of [['description','description'],['version','character_version'],['creator','creator'],['creator_notes','creator_notes']]){
      if(Object.hasOwn(patch,from))d[to]=patch[from];
    }
    if(patch.first_messages){d.first_mes=patch.first_messages[0]??'';d.alternate_greetings=patch.first_messages.slice(1)}
    if(patch.extensions)d.extensions=structuredClone(patch.extensions);
    if(Object.hasOwn(patch,'worldbook'))d.extensions={...d.extensions,world:patch.worldbook??''};
    let avatar=await avatarData(patch.avatar);
    if(avatar===undefined&&typeof patch.avatar==='string'&&patch.avatar!==old?.id+'.png'){
      const source=resolve(patch.avatar);if(source)avatar=(await read(source)).avatar;
    }
    const record=await call('write',{id:old?.id,revision:old?.revision??null,data:d,...(avatar===undefined?{}:{avatar})});
    const item=list.find(r=>r.id===record.id);if(item)item.name=record.name;else list.push({id:record.id,name:record.name});cache.set(record.id,{data:record.data,avatar:record.avatar});announce(record.id);return record;
  }
  api.getCharacterNames=()=>list.map(r=>r.name);api.getCharacterIds=()=>list.map(r=>r.id+'.png');
  api.getCurrentCharacterId=()=>{const row=resolve();return row?row.id+'.png':null};api.getCurrentCharacterName=()=>resolve()?.name??null;
  api.getCharacter=async name=>view(await read(resolve(name)));
  api.createCharacter=async(name,v)=>{await refresh();if(name==='current'||resolve(name))return false;await write(null,name,v);return true};
  api.createOrReplaceCharacter=async(name,v)=>{await refresh();const row=resolve(name);if(name==='current'&&!row)throw Error('当前会话没有单人角色卡');
    await write(row?await read(row):null,name,v);return !row};
  api.replaceCharacter=async(name,v)=>{const old=await read(resolve(name));await write(old,old.name,v)};
  api.updateCharacterWith=async(name,fn)=>{const old=await read(resolve(name));return view(await write(old,old.name,await fn(view(old))))};
  api.deleteCharacter=async(name,options={})=>{const row=resolve(name);if(!row)return false;const {revision}=await read(row);
    const result=await call('delete',{id:row.id,revision,deleteChats:options.delete_chats===true});if(result.deleted){await refresh();announce(row.id)}return result.deleted};
  api.getCharData=(name='current')=>{const row=resolve(name);if(!row)return null;const data=cache.get(row.id)?.data??{name:row.name};
    return {...structuredClone(data),data:structuredClone(data),avatar:row.id+'.png'}};
  api.getCharAvatarPath=name=>{const row=resolve(name);return row?cache.get(row.id)?.avatar||null:null};
  api.importRawCharacter=async(filename,content)=>{
    const raw=JSON.parse(await characterCardText(content)),d=raw.data??raw;if(!d.name||typeof d.name!=='string')throw Error('角色卡缺少名称');
    await refresh();const row=resolve(d.name),header=new Uint8Array(await content.slice(0,8).arrayBuffer());
    const record=await write(row?await read(row):null,d.name,header[0]===137&&header[1]===80?{avatar:content}:{},d);
    return Response.json({file_name:record.id,name:record.name});
  };
  api.getChatHistoryBrief=async(name='current',allowAvatar=true)=>{
    const row=name==='current'?{id:owner}:resolve(name);if(!row||!allowAvatar&&name===row.id+'.png')return null;
    const entries=await Promise.all(['dialogue','story'].map(async mode=>{
      const {rows}=await call('history',{id:row.id,mode});if(!rows.length)return null;
      return {file_name:row.id+'-'+mode+'.jsonl',chat_items:rows.length,mes:rows.at(-1).mes,last_mes:rows.at(-1).send_date};
    }));return entries.filter(Boolean)
  };
  api.getChatHistoryDetail=async data=>{const result={};for(const item of data){const name=item?.file_name??item,match=typeof name==='string'&&/^(.+)-(dialogue|story)\.jsonl$/.exec(name);
      if(!match)throw Error('未知聊天记录');
      result[name]=(await call('history',{id:match[1],mode:match[2]})).rows}
    return result;
  };
  api.RawCharacter=class RawCharacter{
    constructor(data){this.character_data=data}
    static find({name='current'}={}){return api.getCharData(name)}
    static findIndex(name){const row=resolve(name);return row?list.findIndex(r=>r.id===row.id):-1}
    static getChatsFromFiles(data,group){return api.getChatHistoryDetail(data,group)}
    getCardData(){return this.character_data}getAvatarId(){return this.character_data.avatar??''}
    getRegexScripts(){return this.character_data.data?.extensions?.regex_scripts??[]}
    getCharacterBook(){return this.character_data.data?.character_book??null}
    getWorldName(){return this.character_data.data?.extensions?.world??''}
  };
  return async()=>{await refresh();if(legacy)await preload();else if(resolve())await read(resolve())};
}
