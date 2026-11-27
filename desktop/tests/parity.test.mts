import {test} from 'node:test';
import assert from 'node:assert/strict';
import {deflateSync,crc32} from 'node:zlib';
import {mkdir,readFile,writeFile} from 'node:fs/promises';
import {join} from 'node:path';
import {createHash} from 'node:crypto';
import {installPreviews,previewTarget,type Preview} from '../src/mediaPreview.ts';
import {newRole,emptyWorkspace,messagePrompt,readDesktopBackup} from '../src/model.ts';
import {portableExport,portableImport,mergePortable} from '../src/deviceSync.ts';
import {characterCardText} from '../src/cardContainer.ts';
import {localTask,parseTaskIntent} from '../src/taskIntent.ts';
import {senderDevice,rememberedGrant} from '../src/companion.ts';
import {turnPassages} from '../src/referenceLibrary.ts';
const device='abcdef123456';
const jpeg='data:image/jpeg;base64,/9j/4AAQSkZJRgABAQEAYABgAAD/2wBDAAMCAgMCAgMDAwMEAwMEBQgFBQQEBQoHBwYIDAoMDAsKCwsNDhIQDQ4RDgsLEBYQERMUFRUVDA8XGBYUGBIUFRT/2wBDAQMEBAUEBQkFBQkUDQsNFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBT/wAARCAACAAIDASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwD8qqKKKAP/2Q==';
const digest=(text:string)=>createHash('sha256').update(text).digest('hex');
function sample(){
  const work=emptyWorkspace();const a=newRole('base','向导');a.id='guide';
  a.senderGrant={owner:device,epoch:4};a.messages=[{id:'question',text:'渡口在哪里？',mode:'dialogue',mine:true,at:10,passages:[{file:'manual',name:'地图',start:0,text:'渡口在北岸。'}]}];
  const world=newRole('base','探访','group');world.id='journey';world.members=[a.id];world.freeWorld=true;world.presentActors=[];world.actorLocations={guide:'北岸'};
  a.reviews=[{id:'proposal',kind:'memory',subject:'guide',target:'local-user',topic:'行程',value:'查找渡口',source:'question',quote:'渡口',baseline:''}];
  work.conversations.push(a,world);work.worlds[0]!.library=[{id:'manual',name:'地图',text:'渡口在北岸。',enabled:true,scope:'story'}];
  work.worlds[0]!.studyTurns=[{id:'turn',session:'session',created:1,at:2,title:'读地图',question:'渡口在哪',answer:'北岸 [S1]',stage:'complete',quotes:[{name:'地图',digest:'f'.repeat(64),offset:0,text:'渡口在北岸。'}]}];
  work.posts.push({id:'post',world:'base',author:'guide',text:'出发',at:3,saved:true,liked:false,comments:[]});
  const slots:[Preview['slot'],string,string][]=[['avatar','guide','guide'],['cover','guide','guide'],['message','guide','question'],['post','guide','post'],['sticker','local-user',digest(jpeg)]];
  work.worlds[0]!.previews=slots.map(([slot,owner,item])=>({slot,owner,item,id:digest([slot,owner,item].join('/')),label:'渡口',url:jpeg}));
  return work;
}
test('a portable copy preserves cast, sender, quote, proposal, study and saved post across restarts',async()=>{
  const work=sample(),raw=portableExport(work);const restored=emptyWorkspace();portableImport(restored,raw);
  const saved=readDesktopBackup(JSON.parse(JSON.stringify(restored))),r=saved.conversations.find(r=>r.id==='guide')!;
  assert.equal(senderDevice(r.id,device,r.senderGrant),'desktop');assert.equal(r.messages[0]?.passages?.[0]?.start,0);
  assert.equal(r.reviews?.[0]?.quote,'渡口');assert.equal(saved.worlds[0]?.studyTurns?.[0]?.quotes[0]?.text,'渡口在北岸。');
  assert.equal(saved.posts[0]?.saved,true);assert.match(JSON.stringify(messagePrompt(saved,saved.conversations.find(r=>r.id==='journey')!,'story')),/北岸/);
  assert.deepEqual(turnPassages(saved,r,'dialogue'),[]);assert.equal(portableImport(saved,raw),0);
  const dir=process.env.KIVOTOS_PARITY_EXCHANGE;
  if(dir){await mkdir(dir,{recursive:true});await writeFile(join(dir,'desktop.json'),JSON.stringify(raw));
    if(process.env.KIVOTOS_PARITY_RETURN){const mob=emptyWorkspace();portableImport(mob,JSON.parse(await readFile(join(dir,'android.json'),'utf8')));
      const guide=mob.conversations.find(r=>r.id==='guide')!;
      assert.equal(guide.senderGrant?.owner,'phone');assert.equal(guide.messages[0]?.passages?.[0]?.name,'地图');
      assert.equal(mob.conversations.find(r=>r.id==='journey')?.actorLocations?.guide,'南岸');assert.deepEqual(guide.reviews??[],[]);
      assert.equal(guide.syncMemories?.[0]?.text,'查找渡口');assert.equal(mob.worlds[0]?.studyTurns?.length,1);
      assert.equal(mob.worlds[0]?.previews?.length,5);assert.ok(mob.worlds[0]?.previews?.every(p=>p.url===jpeg));}
  }
});
test('previews attach only to the original message, contact, moment or sticker collection',async()=>{
  const restored=emptyWorkspace();portableImport(restored,portableExport(sample()));
  const world=restored.worlds[0]!,items=world.previews!;
  for(const p of items)assert.ok(previewTarget(restored,world,p));
  assert.equal(previewTarget(restored,world,{...items[0]!,slot:'message',item:'absent'}),undefined);
  const kept=new Map<string,string>();
  Object.defineProperty(globalThis,'indexedDB',{configurable:true,value:{open(){
    const result={transaction(){const tx={oncomplete:()=>{},objectStore:()=>({put:(url:string,id:string)=>kept.set(id,url)})};queueMicrotask(()=>tx.oncomplete());return tx;}};
    const request={result,onsuccess:()=>{}};queueMicrotask(()=>request.onsuccess());return request;}}});
  try{
    await installPreviews(restored);
    const role=restored.conversations.find(r=>r.id==='guide')!,id=digest(jpeg);
    assert.equal(role.avatar,jpeg);assert.equal(role.coverKey,id);assert.equal(role.messages[0]?.photoKey,id);
    assert.equal(restored.posts[0]?.photoKey,id);assert.deepEqual(restored.stickers,[id]);assert.equal(kept.get(id),jpeg);
  }finally{Reflect.deleteProperty(globalThis,'indexedDB');}
});
test('an old handoff cannot reclaim a role after a newer exchange or a local backup restore',()=>{
  const work=sample();
  const grant=(epoch:number,owner:string)=>({key:'grant/guide/'+epoch,at:100,side:'android' as const,value:{id:String(epoch),owner}});
  mergePortable(work,[grant(6,'phone'),grant(5,device)]);const role=work.conversations[0]!;
  assert.equal(senderDevice(role.id,device,role.senderGrant),'phone');
  const map=new Map();Object.defineProperty(globalThis,'localStorage',{configurable:true,value:{getItem:(k:string)=>map.get(k)??null,setItem:(k:string,v:string)=>map.set(k,v)}});
  try{rememberedGrant(role.id,role.senderGrant,true);assert.equal(senderDevice(role.id,device,{owner:device,epoch:4}),'phone');}finally{Reflect.deleteProperty(globalThis,'localStorage');}
});
test('compressed PNG character metadata is decoded and damage rejected; unrelated chat stays in chat',async()=>{
  function chunk(type:string,body:Buffer){const bodyType=Buffer.concat([Buffer.from(type),body]);const size=Buffer.alloc(4),crc=Buffer.alloc(4);size.writeUInt32BE(body.length);crc.writeUInt32BE(crc32(bodyType));return Buffer.concat([size,bodyType,crc]);}
  const json=JSON.stringify({data:{name:'向导'}}),raw=Buffer.from(json).toString('base64');
  const png=Buffer.concat([Buffer.from([137,80,78,71,13,10,26,10]),chunk('zTXt',Buffer.concat([Buffer.from('chara\0\0'),deflateSync(raw)])),chunk('IEND',Buffer.alloc(0))]);
  assert.equal(await characterCardText(new Blob([png])),json);png[15]^=1;await assert.rejects(()=>characterCardText(new Blob([png])));
  for(const sample of ['怎么制作 Excel 表格','不要生成 Word 文档','不要创建个人简历','教我如何制作幻灯片'])assert.equal(localTask(sample),undefined);
  assert.equal(localTask('创建一个你们两个的个人简历'),'docx');
  assert.equal(localTask('把笔记整理成 Excel 工作簿'),'xlsx');assert.equal(localTask('你看过这篇报告吗'),undefined);assert.equal(parseTaskIntent('请执行 xlsx'),undefined);
});

