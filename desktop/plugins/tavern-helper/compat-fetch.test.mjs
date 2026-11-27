import test from 'node:test';
import assert from 'node:assert/strict';
import {installFetchFacade} from './compat-fetch.mjs';

const AsyncFunction=Object.getPrototypeOf(async()=>{}).constructor;
for(const stream of [false,true]){
  test('classic wrapper uses opaque top and rewrites native request and '+(stream?'SSE':'JSON')+' response',async()=>{
    let hooks;
    globalThis.window={fetch(){throw Error('unexpected network access')}};
    const host={script:{content:`
        if(top!==window || parent.top!==self)throw Error('wrong window');
        const send=window.fetch;
        top.fetch=async (url,init)=>{
          const body=JSON.parse(init.body);body.temperature=0.25;
          const reply=await send(url,{...init,body:JSON.stringify(body),headers:{'X-Request-ID':'example'}});
          return new Response((await reply.text()).replace('ORIGINAL','changed'),{headers:reply.headers});
        };`},features:{requestHooks:true},registerRequestHook(h){hooks=h;return ()=>{hooks=null}}};
    const api={registerRequestHook:host.registerRequestHook};
    try{
      installFetchFacade(host,api);
      await new AsyncFunction(host.script.content)();
      assert.ok(hooks);
      const event={turnId:'1',headers:{},options:{},stream,model:'local',messages:[{role:'user',content:'hi'}]};
      const patch=await hooks.before(event);assert.equal(patch.temperature,0.25);
      assert.deepEqual(patch.headers,{'x-request-id':'example'});
      const answer=await hooks.after({turnId:'1',text:'ORIGINAL',finishReason:'stop',reasoning:'',toolCalls:[]});
      assert.equal(answer.text,'changed');
      api.registerRequestHook({before(){}});assert.equal(typeof hooks.after,'undefined');
    }finally{delete globalThis.window;delete globalThis[Symbol.for('kivotos.script.window')]}
  });
}

test('one virtual claim per turn, stable references and absent reasoning',async()=>{
  let hooks,network=0;
  globalThis.window={fetch(){network++;return Promise.resolve(Response.json({}))},TavernHelper:{}};
  try{
    const host={features:{requestHooks:true},registerRequestHook(h){hooks=h;return ()=>{}},script:{content:`
      const orig=fetch;
      window.fn=()=>{};
      if(!('TavernHelper' in window)||window.fn!==window.fn||!Reflect.ownKeys(globalThis).includes('TavernHelper'))throw Error('window');
      Object.defineProperty(window,'fetch',{configurable:true,value:async(url,init)=>{
        await Promise.resolve();
        return orig(url,init);
      }});`}};
    installFetchFacade(host,{});
    await new AsyncFunction(host.script.content)();
    const event={model:'ordinary',messages:[],stream:false,headers:{},options:{}};
    await Promise.all(['a','b'].map(turnId=>hooks.before({...event,turnId})));
    await globalThis[Symbol.for('kivotos.script.window')].fetch('/api/backends/chat-completions/generate',{headers:{},body:'{}'});
    assert.equal(network,1);
    for(const id of ['b','a'])assert.deepEqual(await hooks.after({turnId:id,text:id}),{text:id});
  }finally{delete globalThis.window;delete globalThis[Symbol.for('kivotos.script.window')]}
});

for(const [shape,source,want,answer] of [
  ['window.fetch(string, init)',`
    const send=window.fetch;
    window.fetch=async(url,init)=>{const b=JSON.parse(init.body);b.temperature=0.25;return send(url,{...init,body:JSON.stringify(b)});};`,
    p=>p.temperature===0.25,'ORIGINAL'],
  ['globalThis.fetch = fn',`
    const send=globalThis.fetch;
    globalThis.fetch=async(url,init)=>{const b=JSON.parse(init.body);b.top_p=0.7;return send(url,{...init,body:JSON.stringify(b)});};`,
    p=>p.top_p===0.7,'ORIGINAL'],
  ['fetch(new Request(relativeUrl, init))',`
    const send=globalThis.fetch;
    globalThis.fetch=async(url,init)=>{
      const b=JSON.parse(init.body);b.max_tokens=64;
      const req=new Request(url,{method:'POST',headers:init.headers,body:JSON.stringify(b)});
      if(!(req instanceof Request)||!(req instanceof window.Request)||!(req instanceof globalThis.Request))throw Error('bad Request instanceof');
      const res=await send(req);const json=await res.json();
      json.choices[0].message.content+='!';return Response.json(json);
    };`,
    p=>p.max_tokens===64,'ORIGINAL!'],
]) {
  test('bridge covers '+shape,async()=>{
    let hooks;
    globalThis.window={fetch(){throw Error('unexpected network access')}};
    const host={script:{content:source},features:{requestHooks:true},registerRequestHook(h){hooks=h;return ()=>{}}};
    const api={registerRequestHook:host.registerRequestHook};
    try{
      installFetchFacade(host,api);
      await new AsyncFunction(host.script.content)();
      assert.ok(hooks);
      const event={turnId:'shape',headers:{},options:{},stream:false,model:'m',messages:[{role:'user',content:'hi'}]};
      const patch=await hooks.before(event);
      assert.ok(want(patch),JSON.stringify(patch));
      const result=await hooks.after({turnId:'shape',text:'ORIGINAL',finishReason:'stop',reasoning:'',toolCalls:[]});
      assert.equal(result.text,answer);
    }finally{delete globalThis.window;delete globalThis[Symbol.for('kivotos.script.window')]}
  });
}

test('async relative new Request without forwarded headers works for SSE and JSON',async()=>{
  for(const stream of [false,true]){
    let hooks;
    globalThis.window={fetch(){throw Error('unexpected network access')}};
    const host={script:{content:`
      const send=globalThis.fetch;
      globalThis.fetch=async(url,init)=>{
        await new Promise(r=>setTimeout(r,5));
        const b=JSON.parse(init.body);b.top_k=12;
        const req=new Request(url+'?v=1',{method:'POST',body:JSON.stringify(b)});
        const res=await send(req);
        if(res.headers.get('content-type')?.includes('text/event-stream')){
          return new Response((await res.text()).replace('ORIGINAL','STREAMED'),{headers:res.headers});
        }
        const json=await res.json();
        json.choices[0].message.content='REWRITTEN';
        return Response.json(json);
      };`},features:{requestHooks:true},registerRequestHook(h){hooks=h;return ()=>{}}};
    try{
      installFetchFacade(host,{registerRequestHook:host.registerRequestHook});
      await new AsyncFunction(host.script.content)();
      const patch=await hooks.before({turnId:'async-'+stream,headers:{},options:{},stream,model:'m',messages:[{role:'user',content:'hi'}]});
      assert.equal(patch.top_k,12);
      const answer=await hooks.after({turnId:'async-'+stream,text:'ORIGINAL',finishReason:'stop',reasoning:'',toolCalls:[]});
      assert.equal(answer.text,stream?'STREAMED':'REWRITTEN');
    }finally{delete globalThis.window;delete globalThis[Symbol.for('kivotos.script.window')]}
  }
});

test('bridge accepts URL input and binary BodyInit (Uint8Array / Blob)',async()=>{
  let hooks;
  globalThis.window={fetch(){throw Error('unexpected network access')}};
  const host={script:{content:`
    const send=window.fetch;
    let count=0;
    window.fetch=async(url,init)=>{
      const b=JSON.parse(init.body);
      if(++count===1){
        b.temperature=0.4;
        return send(new URL(url,'https://kivotos.invalid'),{method:'POST',headers:init.headers,body:new TextEncoder().encode(JSON.stringify(b))});
      }
      b.presence_penalty=0.5;
      return send(url,{method:'POST',headers:init.headers,body:new Blob([JSON.stringify(b)],{type:'application/json'})});
    };`},features:{requestHooks:true},registerRequestHook(h){hooks=h;return ()=>{}}};
  try{
    installFetchFacade(host,{registerRequestHook:host.registerRequestHook});
    await new AsyncFunction(host.script.content)();
    const p1=await hooks.before({turnId:'u1',headers:{},options:{},stream:false,model:'m',messages:[{role:'user',content:'a'}]});
    assert.equal(p1.temperature,0.4);
    await hooks.after({turnId:'u1',text:'ok',finishReason:'stop',reasoning:'',toolCalls:[]});
    const p2=await hooks.before({turnId:'u2',headers:{},options:{},stream:false,model:'m',messages:[{role:'user',content:'b'}]});
    assert.equal(p2.presence_penalty,0.5);
    await hooks.after({turnId:'u2',text:'ok',finishReason:'stop',reasoning:'',toolCalls:[]});
  }finally{delete globalThis.window;delete globalThis[Symbol.for('kivotos.script.window')]}
});

test('non-virtual relative paths are not rewritten by CompatRequest',async()=>{
  globalThis.window={fetch(){throw Error('unexpected network access')}};
  const host={script:{content:`
    let threw=false;
    try{new Request('/api/worldinfo/get')}catch{threw=true}
    if(!threw)throw Error('non-virtual relative Request should fail fast');
    let extraThrew=false;
    try{new Request('/api/backends/chat-completions/generate-other')}catch{extraThrew=true}
    if(!extraThrew)throw Error('prefix-colliding Request should fail fast');`},features:{requestHooks:true},registerRequestHook(){return ()=>{}}};
  try{
    installFetchFacade(host,{registerRequestHook:host.registerRequestHook});
    await new AsyncFunction(host.script.content)();
  }finally{delete globalThis.window;delete globalThis[Symbol.for('kivotos.script.window')]}
});

test('bridge respects dynamic host.features.fetchBridgeTimeout',async()=>{
  let hooks;
  globalThis.window={fetch(){throw Error('unexpected network access')}};
  const features={requestHooks:true,fetchBridgeTimeout:1000};
  const host={script:{content:`
    window.fetch=()=>new Promise(()=>{});`},features,registerRequestHook(h){hooks=h;return ()=>{}}};
  try{
    installFetchFacade(host,{registerRequestHook:host.registerRequestHook});
    await new AsyncFunction(host.script.content)();
    const start=Date.now();
    await assert.rejects(()=>hooks.before({turnId:'slow',headers:{},options:{},stream:false,model:'m',messages:[]}),/等待转交请求超时/);
    const elapsed=Date.now()-start;
    assert.ok(elapsed>=950&&elapsed<3000,'expected ~1000ms timeout, got '+elapsed);
  }finally{delete globalThis.window;delete globalThis[Symbol.for('kivotos.script.window')]}
});

test('out-of-range patch fields are clamped or dropped, never the whole turn',async()=>{
  let hooks;
  globalThis.window={fetch(){throw Error('unexpected network access')}};
  const host={script:{content:`
    const send=window.fetch;
    window.fetch=async(url,init)=>{
      const b=JSON.parse(init.body);b.max_tokens=65536;b.temperature=3;b.top_p=-1;
      b.reasoning_effort='xhigh';b.stop=['a','b','c','d','e'];
      return send(url,{...init,body:JSON.stringify(b)});
    };`},features:{requestHooks:true},registerRequestHook(h){hooks=h;return ()=>{}}};
  try{
    installFetchFacade(host,{registerRequestHook:host.registerRequestHook});
    await new AsyncFunction(host.script.content)();
    const patch=await hooks.before({turnId:'clamp',headers:{},options:{},stream:false,model:'m',messages:[{role:'user',content:'hi'}]});
    assert.equal(patch.max_tokens,32768);
    assert.equal(patch.temperature,2);
    assert.equal(patch.top_p,0);
    assert.ok(!('reasoning_effort' in patch));
    assert.deepEqual(patch.stop,['a','b','c','d']);
    await hooks.after({turnId:'clamp',text:'ok',finishReason:'stop',reasoning:'',toolCalls:[]});
  }finally{delete globalThis.window;delete globalThis[Symbol.for('kivotos.script.window')]}
});

test('virtual request metadata stays local and only valid changed fields reach the host',async()=>{
  let hooks;
  globalThis.window={fetch(){throw Error('unexpected network access')}};
  const host={features:{requestHooks:true},registerRequestHook(h){hooks=h;return ()=>{}},script:{content:`
    const send=fetch;
    window.fetch=(url,init)=>{
      const b=JSON.parse(init.body);
      if(b.type!=='normal'||b.kivotos_native_turn!==true)throw Error('missing routing metadata');
      Object.assign(b,window.edits);
      return send(url,{...init,headers:{...init.headers,...window.extraHeaders},body:JSON.stringify(b)});
    };`}};
  try{
    installFetchFacade(host,{});await new AsyncFunction(host.script.content)();
    const tool={type:'function',function:{name:'write',parameters:{type:'object'}}};
    const event={turnId:'diff',headers:{},model:'m',stream:false,truncatedContext:true,
      messages:[{role:'user',content:'history'}],options:{temperature:1,top_p:0.9,top_k:2,max_tokens:30,presence_penalty:0,frequency_penalty:0,tools:[tool],tool_choice:'auto',stop:['x'],reasoning_effort:'low'}};
    for(const [edits,headers,expected] of [
      [{},{},{}],
      [{messages:[{role:'user',content:'changed'}],temperature:0.5},{},{temperature:0.5}],
      [{tools:[tool,tool],tool_choice:{type:'function',function:{name:'missing'}},top_k:3},{},{top_k:3}],
      [{tool_choice:{type:'function',function:{name:'write'}}},{},{tool_choice:{type:'function',function:{name:'write'}}}],
      [{MoDel:'m2',hEadErS:{},extra_body:{Authorization:'x',TYPE:'x',Kivotos_Native_Turn:true,ToP_P:1,custom:42}},{'x-request-id':'x'.repeat(257),'x-effort-level':'é','effort-level':'mid'},{headers:{'effort-level':'mid'},extra_body:{custom:42}}],
    ]){
      window.edits=edits;window.extraHeaders=headers;
      assert.deepEqual(await hooks.before(event),expected);await hooks.after({turnId:'diff',text:'ok'});
    }
  }finally{delete globalThis.window;delete globalThis[Symbol.for('kivotos.script.window')]}
});
