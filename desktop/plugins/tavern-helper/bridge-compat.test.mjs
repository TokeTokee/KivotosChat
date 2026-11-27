import test from 'node:test';
import assert from 'node:assert/strict';
import {installShared} from './shared.mjs';
import {installCustomModel} from './custom-model.mjs';
import {installSlash} from './slash.mjs';
import {installFrontendApi} from './frontend-api.mjs';

test('two JSON-only panels pass nested callbacks, propagate errors, and expire handles',async()=>{
 const bus=new Map();
 function panel(id){
   const api={eventEmit:async(_channel,packet)=>{for(const [other,f] of bus)if(other!==id)queueMicrotask(()=>f(JSON.parse(JSON.stringify(packet))))}};
   installShared({script:{id}},api,fn=>bus.set(id,fn));return api;
 }
 const a=panel('one'),b=panel('two');let later;
 await a.initializeGlobal('CallbackTest',{async run({hooks},x){later=hooks[0];return await later(x)}});
 const svc=await b.waitGlobalInitialized('CallbackTest',2000);
 assert.equal(await svc.run({hooks:[n=>n*3]},6),18);
 await assert.rejects(later(3),/回调已结束/);
 await assert.rejects(svc.run({hooks:[()=>{throw Error('failed hook')}]},2),/failed hook/);
 delete globalThis.CallbackTest;
});

test('STscript arithmetic resolves local operands and sorts numeric arrays',async()=>{
 const api={getVariables:()=>({}),substituteMacros:s=>s,getLastMessageId:()=>4,getChatMessages:q=>[{message:q}]};
 installSlash({},api,{},()=>{});
 assert.equal(await api.triggerSlash('/let a 3 | /add 2 a | /mul {{pipe}} 2 | /sqrt'),String(Math.sqrt(10)));
 assert.equal(await api.triggerSlash('/sub [20,5,2]'),'13');
 assert.equal(await api.triggerSlash('/sort [3,13,2]'),'[2,3,13]');
 assert.equal(await api.triggerSlash('/messages names=off'),'0-4');
});

test('plugin file URLs roundtrip upload, read and delete; custom JSON route removes cleanly',async()=>{
 const files=new Map(),services=new Map();
 const api={uploadTavernFile:async(n,s)=>files.set(n,s),deleteTavernFile:async n=>files.delete(n),
   getTavernFile:async n=>files.has(n)?new Response(atob(files.get(n))):new Response(null,{status:404}),
   waitGlobalInitialized:async n=>{if(!services.has(n))throw Error();return services.get(n)},initializeGlobal:async(n,s)=>services.set(n,s),
   [Symbol.for('kivotos.services')]:{remove:n=>services.delete(n)}};
 const ctx={},scope={location:new URL('https://host.invalid/'),fetch:()=>{throw Error('unexpected network')}};
 installFrontendApi({features:{}},api,ctx,scope);
 const post=(path,arg)=>scope.fetch(path,{method:'POST',body:JSON.stringify(arg)});
 const {path}=await (await post('/api/files/upload',{name:'测 试.txt',data:btoa('hello')})).json();
 assert.equal(await (await scope.fetch(path)).text(),'hello');
 assert.deepEqual(await (await post('/api/files/verify',{urls:[path]})).json(),{[path]:true});
 assert.equal((await post('/api/files/delete',{path})).status,200);assert.equal((await scope.fetch(path)).status,404);
 const remove=await ctx.registerPluginRoute('POST','/api/plugins/test/welcome',r=>[r.body,r.query]);
 assert.deepEqual(await (await post('/api/plugins/test/welcome?q=5',{x:1})).json(),[{x:1},[['q','5']]]);
 remove();assert.equal((await post('/api/plugins/test/welcome',{})).status,501);
});

test('Claude and Gemini transports serialize native requests and process actual SSE frame shapes',async t=>{
 for(const source of ['claude','makersuite']){
   const requests=[],parts=[],api={},run=installCustomModel(api),claude=source==='claude';
   const events=claude?[{type:'content_block_delta',delta:{type:'text_delta',text:'one'}},{type:'content_block_delta',delta:{type:'text_delta',text:'two'}},{type:'message_stop'}]:
     [{candidates:[{content:{parts:[{text:'one'}]}}]},{candidates:[{content:{parts:[{text:'two'}]},finishReason:'STOP'}]}];
   const mocked=t.mock.method(globalThis,'fetch',async(url,options)=>{
     requests.push([url,options]);
     if(!options.body)return Response.json(claude?{data:[{id:'test'}]}:{models:[{name:'models/test',supportedGenerationMethods:['generateContent']}]});
     return new Response(events.map(row=>'data: '+JSON.stringify(row)+'\r\n\r\n').join(''));
   });
   const c={source,model:'test',key:'fixture-only'};
   assert.deepEqual(await api.getModelList(c),['test']);
   assert.equal(await run({custom_api:c,should_stream:true},[{role:'system',content:'rule'},{role:'user',content:'hi'}],null,x=>parts.push(x)),'onetwo');
   assert.deepEqual(parts,['one','two']);const [url,opts]=requests[1],payload=JSON.parse(opts.body);
   assert.equal(url.pathname,claude?'/v1/messages':'/v1beta/models/test:streamGenerateContent');
   assert.equal(claude?payload.system:payload.systemInstruction.parts[0].text,'rule');
   assert.equal(opts.credentials,'omit');assert.equal(opts.headers[claude?'x-api-key':'x-goog-api-key'],'fixture-only');
   mocked.mock.restore();
 }
});


import {installQuickReplies} from './quick-replies.mjs';

test('quick reply sets execute original command bodies, bind args and retain scope',async()=>{
 let entry=null;
 const host={current:{room:'one'},request:async(kind,q)=>{
   assert.equal(kind,'storage');
   if(q.action==='read')return structuredClone(entry);
   assert.equal(q.revision,entry?.revision??null);entry={revision:(entry?.revision??0)+1,value:structuredClone(q.value)};
 }};
 const api={getVariables:()=>({}),substituteMacros:x=>x};
 installQuickReplies(host,api);installSlash(host,api,{},()=>{});
 const quick=api[Symbol.for('kivotos.quick-replies')];
 await quick.save({name:'Example',quickReplySlots:[{label:'double',mes:'/mul {{arg::x}} 2'}]});
 assert.equal(await api.triggerSlash('/run x=4 Example.double'),'8');
 await api.triggerSlash('/qr-chat-set-on Example');
 assert.deepEqual(JSON.parse(await api.triggerSlash('/qr-list Example')),['double']);
 assert.equal(await api.triggerSlash('/run x=5 double'),'10');
 host.current.room='two';await assert.rejects(api.triggerSlash('/run x=6 double'));
 await api.triggerSlash('/qr-create set=Example label=triple /mul 3 3');
 assert.equal(await api.triggerSlash('/run Example.triple'),'9');
 await quick.remove('Example');
 assert.deepEqual(JSON.parse(await api.triggerSlash('/qr-set-list')),[]);
});

test('native chat completion endpoint reuses configured generation and preserves role order',async()=>{
 const queue=[];const host={features:{hostVersion:'test'},current:{room:'one:dialogue'}},api={generateRaw:async cfg=>{queue.push(cfg);return 'ok'}};
 const scope={fetch:async()=>{throw Error('unexpected external fetch')},location:new URL('https://panel.invalid/')};
 installFrontendApi(host,api,{},scope);
 const messages=[{role:'system',content:'system'},{role:'user',content:'hello'}],post=q=>scope.fetch('/api/backends/chat-completions/generate',{method:'POST',body:JSON.stringify(q)});
 const response=await post({messages});assert.equal(response.status,200);
 assert.equal((await response.json()).choices[0].message.content,'ok');assert.deepEqual(queue[0].ordered_prompts,messages);
 assert.equal((await post({messages,stream:true})).status,422);assert.equal(queue.length,1);
});

// SillyTavern-Docs, For_Contributors/st-script.md, commit 2148f90c413ab379185d869bee23c86caf8048a7.
test('upstream STscript bodies execute through quick replies by label',async()=>{
 const output={};const previous=globalThis.document;globalThis.document={querySelector:()=>output};
 let record;const host={current:{room:'qa'},request:async(_op,q)=>q.action==='read'?record:record={revision:1,value:q.value}};
 const api={getVariables:()=>({}),substituteMacros:s=>s};installQuickReplies(host,api);installSlash(host,api,{},()=>{});
 try{const samples=[["/let myClosure {: a=1 b=\n    /echo a is {{var::a}} and b is {{var::b}}\n:} |\n/:myClosure b=10", "a is 1 and b is 10"], ["/let x |\n/let y 2 |\n/var x 1 |\n/var y |\n/echo x is {{var::x}} and y is {{pipe}}.", "x is 1 and y is 2."], ["// if with closures |\n/if left=1 rule=eq right=1\n    else={:\n        /echo not equal |\n        /return 0\n    :}\n    {:\n        /echo equal |\n        /return {{pipe}}\n    :}", "equal"]];
 const quick=api[Symbol.for('kivotos.quick-replies')];
 await quick.save({name:'Upstream',quickReplySlots:samples.map(([mes],i)=>({label:'sample'+i,mes}))});
 for(const [i,[,expected]] of samples.entries())assert.equal(await api.triggerSlash('/:Upstream.sample'+i),expected);
 }finally{globalThis.document=previous}
});

test('legacy MVU replaces its own buttons using the two-argument signature',async()=>{
  const {installButtons}=await import('./buttons.mjs');
  let rows=[];
  const api={getScriptId:()=>'mvu',getButtonEvent:n=>'btn:'+n,getScriptButtons:()=>rows,replaceScriptButtons:v=>{rows=v}};
  const host={script:{id:'mvu'},post(){},request:async()=>null};
  await installButtons(host,api,()=>{})();
  api.replaceScriptButtons('mvu',[{name:'重新处理变量',visible:false}]);
  assert.deepEqual(rows,[{name:'重新处理变量',visible:false}]);
  assert.throws(()=>api.replaceScriptButtons('other',[]));
});
