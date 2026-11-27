import {installLibrary} from './library.mjs';
import test from 'node:test';
import assert from 'node:assert/strict';
import {installWebStorage} from './web-storage.mjs';
import {installEventDelivery} from './event-delivery.mjs';
import {installFrontendApi} from './frontend-api.mjs';

test('storage replays concurrent edits, persists deletion and keeps session values with their frame',async()=>{
  let current=null,version=0,conflicts=0;
  const frames=[];
  function frame(){
    const handlers=new Map(),scope={};
    const host={post:(type,{name,args})=>{for(const f of frames)if(f!==handlers)f.get(name)?.(...args)},
      async request(type,v){
        await Promise.resolve();
        if(v.action==='read')return structuredClone(current);
        if(v.revision!==(current?.revision??null)){conflicts++;throw Error('conflict')}
        current={value:structuredClone(v.value),revision:String(++version)};return current;
      }};
    frames.push(handlers);
    return {...installWebStorage(host,(e,f)=>handlers.set(e,f),scope),...scope,
      local:scope.localStorage,session:scope.sessionStorage};
  }
  const a=frame(),b=frame();await Promise.all([a.ready(),b.ready()]);
  a.local.setItem('tab','world');b.local.filter='bag';a.session.only='A';
  await Promise.all([a.flush(),b.flush()]);
  assert.ok(conflicts>0);const reopened=frame();await reopened.ready();
  assert.deepEqual({...reopened.local},{tab:'world',filter:'bag'});
  assert.equal(b.session.getItem('only'),null);
  delete reopened.local.tab;await reopened.flush();const again=frame();await again.ready();
  assert.deepEqual(Object.keys(again.local),['filter']);assert.equal(again.local.key(0),'filter');
  assert.equal(again.session.length,0);assert.throws(()=>again.local.setItem('oversized','x'.repeat(2700000)),{name:'QuotaExceededError'});
});

test('awaited room events preserve nested identities, deletion and ordered asynchronous listener updates',async()=>{
  const frames=[];
  const flush=()=>new Promise(resolve=>setTimeout(resolve,1));
  function frame(id){
    const observers=new Map(),handlers=new Map(),api={eventEmit:async()=>{}};
    frames.push(observers);
    const post=(_,packet)=>{for(const f of frames)if(f!==observers)queueMicrotask(()=>f.get(packet.name)?.(...structuredClone(packet.args)))};
    const notify=installEventDelivery({script:{id},post},api,(k,v)=>observers.set(k,v),handlers,async(k,...a)=>{
      for(const fn of handlers.get(k)?.keys()??[])await fn(...a);
    });
    return {api,on(k,fn){handlers.set(k,new Map([[fn,false]]));notify()}};
  }
  const a=frame('producer'),b=frame('validator'),c=frame('editor');let calls=0;
  b.on('mag_variable_update_ended',async d=>{await flush();d.stats.score++;delete d.obsolete;d.items.push('key');calls++});
  c.on('mag_variable_update_ended',d=>{d.stats.score*=2;calls++});
  await flush();const stats={score:2},items=[],data={stats,items,obsolete:1};
  await a.api.eventEmit('mag_variable_update_ended',data);
  assert.equal(calls,2);assert.equal(data.stats,stats);assert.equal(data.items,items);
  assert.deepEqual(data,{stats:{score:6},items:['key']});
  b.on('reject',()=>{throw Error('listener rejected')});await flush();
  await assert.rejects(a.api.eventEmitAndWait('reject'),/listener rejected/);
});

test('local HTTP calls resolve in opaque frames and external HTTP keeps its original transport',async()=>{
  const reads=[],external=[],scope={location:{href:'about:srcdoc',origin:'null'},fetch:async(...a)=>{external.push(a);return new Response('remote')}};
  const macro=new Map(),ctx={name1:'user',name2:'actor',chatMetadata:{m:1}};
  const api={getCharacterIds:()=>['actor.png'],getCharacter:async id=>reads.push(id),getCharData:id=>({name:'Actor',avatar:id}),
    getWorldbookNames:()=>['School'],getWorldbook:async()=>[{uid:2,name:'gate',content:'open',position:{type:'before_author_note'}}],
    getChatHistoryDetail:async files=>({[files[0]]:[{name:'Actor',mes:'hello'}]}),registerMacroLike:(key,fn)=>{macro.set(key,fn);return {unregister:()=>macro.delete(key)}}};
  installFrontendApi({features:{hostVersion:'KivotosChat 1.0.101'},current:{room:'actor:story'}},api,ctx,scope);
  const post=(path,v)=>scope.fetch(path,{method:'POST',body:JSON.stringify(v)});
  assert.equal((await (await scope.fetch('/version')).json()).pkgVersion,'1.0.101');
  const r=await (await post('/api/worldinfo/get',{name:'School'})).json();assert.equal(r.entries[2].position,2);
  assert.deepEqual(await (await post('/api/characters/all',{})).json(),[{name:'Actor',avatar:'actor.png'}]);assert.deepEqual(reads,['actor.png']);
  const exported=await (await post('/api/chats/export',{file:'actor-story.jsonl',format:'jsonl'})).json();
  assert.equal(JSON.parse(exported.result.split('\n')[1]).mes,'hello');
  assert.equal((await post('/api/private',{})).status,501);assert.equal((await scope.fetch('/api/characters/get')).status,405);
  assert.equal(await (await scope.fetch('https://example.org/api/private')).text(),'remote');assert.equal(external.length,1);
  ctx.registerMacro('sample?',()=>5);assert.equal([...macro.keys()][0].test('{{sample?}}'),true);
  ctx.unregisterMacro('sample?');assert.equal(macro.size,0);
});

test('imported worldbook retains opaque metadata and UID through HTTP and native script edits',async()=>{
  let saved=null,revision=0;
  const host={features:{},current:{name:'Actor',room:'actor:dialogue',rows:[]},post(){},
    async request(_,q){if(q.action==='read')return structuredClone(saved);
      assert.equal(q.revision,saved?.revision??null);saved={value:structuredClone(q.value),revision:String(++revision)};return saved}};
  const api={getChatWorldbookName:()=>'actor-worldbook'},scope={location:{href:'about:srcdoc',origin:'null'},fetch:globalThis.fetch},ctx={};
  const lib=installLibrary(host,api,()=>{},{book:()=>null});await lib.ready();
  installFrontendApi(host,api,ctx,scope);
  const book={name:'Harbor',extensions:{custom:true},entries:{21:{comment:'Gate',key:['port'],selective:false,keysecondary:['missing'],
    probability:16,useProbability:false,caseSensitive:true,position:4,role:2,depth:1,content:'open',myFlag:42}}};
  const {name}=await (await api.importRawWorldbook('area.json',JSON.stringify(book))).json();
  const post=(route,data)=>scope.fetch('/api/worldinfo/'+route,{method:'POST',body:JSON.stringify(data)});
  const before=await (await post('get',{name})).json();
  assert.deepEqual(before.extensions,book.extensions);assert.equal(before.entries[21].myFlag,42);
  assert.equal(before.entries[21].useProbability,false);assert.equal(before.entries[21].probability,16);
  await api.rebindGlobalWorldbooks([name]);api.substituteMacros=s=>s;
  assert.equal((await lib.selected(['PORT'])).length,0);assert.equal((await lib.selected(['port']))[0].role,'assistant');
  const invalid=await post('edit',{name,data:{entries:{21:{...before.entries[21],position:32}}}});
  assert.equal(invalid.status,400);assert.deepEqual(await (await post('get',{name})).json(),before);
  assert.equal((await post('delete',{name})).status,200);assert.deepEqual(api.getGlobalWorldbookNames(),[]);
});
