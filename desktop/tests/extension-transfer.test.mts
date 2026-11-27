import test from 'node:test';
import assert from 'node:assert/strict';
import {runExtensionTransfer,runManualExtensionTransfer} from '../src/extensionTransfer.js';
import {defaultScope,permits} from '../src/syncScope.ts';

function device(){
  const library:any={extension:{id:'tavern-helper',runtime:'LOCAL HOST ONLY'},scripts:[],registry:{}};
  const prefs:Record<string,string>={};
  const store=new Map<string,any>();let baseline:Record<string,string>={},serial=0;
  function put(bucket:string,name:string,value:any){store.set(JSON.stringify([bucket,name]),{bucket,name,value,revision:String(++serial)})}
  async function pass(wire:any,publish=true){
    const plan=await runExtensionTransfer(library,prefs,baseline,wire,publish,()=>({
      portableKeys:async(buckets:string[])=>[...store.values()].filter(v=>buckets.includes(v.bucket)).map(v=>[v.bucket,v.name]),
      execute:async(r:any)=>{
        const key=JSON.stringify([r.bucket,r.name]);if(r.action==='read')return store.get(key)??null;assert.equal(r.revision,store.get(key)?.revision??null);
        if(r.action==='remove')store.delete(key);else put(r.bucket,r.name,r.value);
      },close(){}
    }));
    assert.ok(plan);
    if(plan.library)Object.assign(library,plan.library);
    for(const [k,r] of Object.entries(plan.prefs)){if(r===null)delete prefs[k];else prefs[k]=String(r)}
    baseline=plan.baseline;
    for(const [k,v] of Object.entries(plan.outgoing)){if(v===null)delete wire[k];else wire[k]=v}
    return plan;
  }
  return {library,prefs,put,store,pass};
}
test('incremental script, shared floor, vault file and worldbook sync restores after partial delivery',async()=>{
  const a=device(),b=device(),out:any={};
  a.library.scripts.push({id:'public-script',name:'test',content:'return 1',enabled:true});
  const vars=JSON.stringify(['chat-extension-shared','tavern-helper','message','room:dialogue']);
  a.prefs[vars]=JSON.stringify({floor:{counter:8}});
  a.put('worldbooks','catalog',{books:['庭院']});
  a.put('files','emoji.json',{contents:'⭐'.repeat(31990)+'🧪'.repeat(40000)});
  a.put('web-storage','local',[['password','LOCAL'],['tab','last']]);
  a.put('script-configuration','catalog',{api_key:'LOCAL'});
  await a.pass(out);
  assert.doesNotMatch(JSON.stringify(out),/LOCAL/);
  const fileHead:any=Object.entries(out).find(([,r]:any)=>r.address?.includes('files'));
  const missing=fileHead[0].replace(/0$/,fileHead[1].revision+'-1'),part=out[missing];
  const localWire={...out};delete localWire[missing];
  await b.pass(localWire);
  assert.equal(b.store.has('["files","emoji.json"]'),false);
  assert.equal(b.library.scripts[0].enabled,false);
  assert.deepEqual(b.store.get('["web-storage","local"]').value,[['tab','last']]);
  assert.equal(JSON.parse(b.prefs[vars]).floor.counter,8);
  assert.deepEqual(b.store.get('["worldbooks","catalog"]').value,{books:['庭院']});
  localWire[missing]=part;await b.pass(localWire);
  assert.deepEqual(b.store.get('["files","emoji.json"]').value,a.store.get('["files","emoji.json"]').value);
  assert.deepEqual((await b.pass(localWire)).outgoing,{});
  b.library.scripts[0].enabled=true;
  assert.deepEqual((await b.pass(localWire)).outgoing,{});
  a.library.scripts=[];a.store.delete('["worldbooks","catalog"]');
  const deleted=await a.pass(out);Object.assign(localWire,deleted.outgoing);await b.pass(localWire);
  assert.deepEqual(b.library.scripts,[]);assert.equal(b.store.has('["worldbooks","catalog"]'),false);
});
test('corrupted part and unexpected vault destination never install; local edited code disables peer until approved',async()=>{
  const a=device(),b=device(),out:any={};
  a.library.scripts.push({id:'a',content:'hello',enabled:true,name:'a'});await a.pass(out);
  const [k,row]:any=Object.entries(out)[0];await b.pass({[k]:{...row,body:row.body+'BAD'}});
  assert.equal(b.library.scripts.length,0);
  await b.pass(out);b.library.scripts[0].enabled=true;
  a.library.scripts[0].content='updated';await a.pass(out);await b.pass(out);
  assert.equal(b.library.scripts[0].content,'updated');assert.equal(b.library.scripts[0].enabled,false);
  assert.equal((await b.pass({[k]:{...row,address:['vault','client-secrets','model']}})).library,null);
});
test('device scope explicitly selects all-roles plugin records',()=>{
  const p=defaultScope();const id='addon/'+'0'.repeat(64)+'/0';
  assert.equal(permits(p,'desktop',id,null),false);
  p.desktop.groups.push('addons');assert.equal(permits(p,'desktop',id,null),true);
  p.desktop.roles=['r1'];assert.equal(permits(p,'desktop',id,null),false);
  assert.equal(permits(p,'phone',id,null),false);
});


test('interleaved concurrent file revisions reconstruct the winning head from immutable chunks',async()=>{
  const first=device(),second=device(),receiver=device(),a:any={},b:any={};
  first.put('files','x',{data:'a'.repeat(150000)});
  second.put('files','x',{data:'b'.repeat(150000)});
  await first.pass(a);await second.pass(b);
  const mixed={...b,...a};
  await receiver.pass(mixed,false);
  assert.equal(receiver.store.get('["files","x"]').value.data, 'a'.repeat(150000));
  await receiver.pass({...a,...b},false);
  assert.equal(receiver.store.get('["files","x"]').value.data, 'b'.repeat(150000));
});

test('wire payload is the same codec as Android and an absent host cannot install peer-supplied code',async()=>{
  const {readFile}=await import('node:fs/promises');
  const file=new URL('../src/extensionTransfer.js',import.meta.url);
  const source=await readFile(file,'utf8');
  const asset=await readFile(new URL('../../ArduinoProject/app/src/main/assets/chat-extension-transfer.js',import.meta.url),'utf8').catch((e:any)=>{if(e.code==='ENOENT')return null;throw e});
  if(asset!==null)assert.equal(asset,source.replaceAll('export async function','async function').replaceAll('export function','function'));
  assert.equal(await runExtensionTransfer({scripts:[]},{},{},{},true,()=>{throw Error('unexpected')}),null);
});

test('an explicit Wi-Fi exchange stages a complete layer and disabled scripts on a fresh installation',async()=>{
  const layer={schema:'kivotos.chat-extension.v1',id:'tavern-helper',name:'Helper',runtime:'void 0;'.repeat(13000)};
  const open=()=>({portableKeys:async()=>[],execute:async()=>null,close(){}});
  const sender=await runManualExtensionTransfer({extension:layer,scripts:[{id:'foo',name:'foo',content:'1',enabled:true}]},{},{},{},true,open as any);
  const chunks=Object.fromEntries(Object.entries(sender.outgoing).filter(([,v])=>v!==null)) as Record<string,Record<string,unknown>>;
  const last=Object.keys(chunks).find(k=>k.endsWith('-2'))!;
  const partial={...chunks};delete partial[last];
  const waiting=await runManualExtensionTransfer({scripts:[]},{},{},partial,true,open as any);
  assert.equal(waiting.offer,null);
  const receiver:any={scripts:[]};
  const ready=await runManualExtensionTransfer(receiver,{},{},chunks,true,open as any);
  assert.deepEqual(ready.offer,layer);assert.equal(receiver.extension,undefined);assert.equal(ready.library?.scripts[0]?.enabled,false);
  assert.equal(Object.keys(ready.outgoing).length,0);
  const older={extension:{...layer,runtime:'old'},scripts:[]};
  const first=await runManualExtensionTransfer(older,{},{},chunks,true,open as any);
  Object.assign(older,first.library);
  const next=await runManualExtensionTransfer(older,{},first.baseline,chunks,true,open as any);
  assert.equal(next.offer?.runtime,layer.runtime);assert.equal(Object.keys(next.outgoing).length,0);
});
