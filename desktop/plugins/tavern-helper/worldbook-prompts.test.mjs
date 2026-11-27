import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {runInNewContext,runInThisContext} from 'node:vm';
import {templateService} from './template-service.mjs';
import {installLibrary} from './library.mjs';
import {installLorebook} from './lorebook.mjs';
import {installFrontendApi} from './frontend-api.mjs';
import {listenChatPrompts,withChatPrompts} from '../../src/chatExtensionPrompts.ts';

export async function testLibrary(){
  const store=new Map(),api={getChatWorldbookName:()=>'native',substituteMacros:s=>s};
  const host={features:{},current:{name:'Hero',room:'demo:story',rows:[]},post(){},async request(_,request){
    const k=request.bucket+request.name,old=store.get(k);
    if(request.action==='read')return structuredClone(old??null);
    assert.equal(request.revision,old?.revision??null);
    store.set(k,{value:structuredClone(request.value),revision:(old?.revision??0)+1});
  }};
  const library=installLibrary(host,api,()=>{},{book:()=>null});await library.ready();
  installLorebook(api);
  installFrontendApi(host,api,{}, {fetch,location:{href:'about:srcdoc',origin:'null'}});
  return {api,library,host};
}

test('worldbooks scan across books, extend depth, prioritize scored groups and keep lexical vectors local',async()=>{
  const {api,library}=await testLibrary();
  const selective=(name,keys,extra={})=>({name,content:name,strategy:{type:'selective',keys},extra});
  await api.createWorldbook('first',[selective('next-step',[/PORT/i]),selective('miss',['port'],{group:'g'}),selective('winner',['port','dock'],{group:'g'})]);
  await api.createWorldbook('second',[selective('cross-book',['next-step']),{name:'v',content:'orchard harvest apples',strategy:{type:'vectorized'}},
    {name:'noise',content:'frozen galactic satellites',strategy:{type:'vectorized'}}]);
  await api.setLorebookSettings({selected_global_lorebooks:['second','first'],scan_depth:1,max_depth:4,min_activations:4,use_group_scoring:true});
  const hits=await library.selected(['PORT dock','orchard harvest']);
  assert.deepEqual(new Set(hits.map(x=>x.content)),new Set(['orchard harvest apples','winner','next-step','cross-book']));
  await api.setLorebookSettings({budget_cap:1});
  assert.deepEqual(await library.selected(['PORT dock']),[]);
  await api.replaceLorebookEntries('first',[{comment:'before',position:'at_depth_as_user',depth:2,type:'constant',content:'x',case_sensitive:true,group:'t',group_prioritized:true}]);
  const [read]=await api.getLorebookEntries('first',{filter:{group:'t'}});
  assert.equal(read.position,'at_depth_as_user');assert.equal(read.case_sensitive,true);
  await api.setLorebookEntries('first',[{uid:read.uid,comment:'renamed'}]);
  assert.equal((await api.getWorldbook('first'))[0].position.role,'user');
});

test('active EJS entry renders automatically and outlet data is only substituted at its named use',async()=>{
  const {api,library}=await testLibrary();
  const seen=[];
  api[Symbol.for('kivotos.services')]={owns:()=>true,lookup:()=>({
    async prepareContext(context){return context},
    async evalTemplate(source,context){seen.push(context.world_info.world);return source.replace('<%= n %>','2')}
  })};
  await api.createWorldbook('scenes',[
    {content:'east <%= n %>',name:'sign',strategy:{type:'constant'},position:{type:'outlet'},extra:{outletName:'location'}},
    {name:'@INJECT: target=assistant index=1 at=after role=user',content:'after',enabled:false},
    {name:'@INJECT: pos=1 role=user',content:'head',enabled:false}
  ]);
  await api.rebindGlobalWorldbooks(['scenes']);
  const off=listenChatPrompts('scenes',h=>library.selected(h));
  try{
    const input=[{role:'system',content:'place {{outlet::location}}'},{role:'assistant',content:'hi'}];
    assert.deepEqual(await withChatPrompts('scenes',input),[{role:'user',content:'head'},{role:'system',content:'place east 2'},input[1],{role:'user',content:'after'}]);
    assert.deepEqual(seen,['scenes']);
  }finally{off()}
});

test('EJS variable helpers persist into the selected native floor and respect scope and conditional writes',async()=>{
  const context={};runInNewContext(readFileSync(new URL('lodash.min.js',import.meta.url),'utf8'),context);globalThis._=context._;
  const base={global:{},chat:{},message:{floor:{score:2}}};
  const host={script:{},current:{room:'test',name:'hero',user:'user',rows:[{id:'floor',name:'hero',text:'line'}],shared:base}};
  const api={getAllVariables:()=>({score:2}),getCurrentCharacterId:()=>1,getLastMessageId:()=>0,
    getVariables:o=>structuredClone(o.type==='message'?base.message.floor:base[o.type]),
    replaceVariables(data,o){if(o.type==='message')base.message.floor=data;else base[o.type]=data}};
  const env=await templateService(host,api).prepareContext();
  assert.equal(env.incvar('score',3),5);
  assert.equal(base.message.floor.score,5);assert.equal(env.getvar('score'),5);
  assert.equal(env.setvar('score',70,'nx'),undefined);
  assert.equal(env.setvar('bag.key','blue','global'),'blue');
  assert.equal(env.getvar('bag.key','global'),'blue');
  assert.deepEqual(env.getChatMessages(-1,'assistant'),['line']);
});

test('opt-in retrieval uses explicit embedding and tokenizer routes, reuses vectors and keeps bearer credentials scoped',async()=>{
  const text=readFileSync(new URL('retrieval-script.js',import.meta.url),'utf8');
  const addon=JSON.parse(readFileSync(new URL('可选脚本/世界书语义检索.json',import.meta.url),'utf8'));
  assert.equal(addon.content.replace(/\r\n/g,'\n'),text.replace(/\r\n/g,'\n'));
  const make=runInNewContext(text.slice(0,text.lastIndexOf('renderRetrievalSettings();'))+'retrievalSession', {AbortController,setTimeout,clearTimeout,Float32Array});
  const {api,library}=await testLibrary();
  await api.createWorldbook('books',[
    {name:'medical',content:'the infirmary',strategy:{type:'vectorized'}},
    {name:'vehicle',content:'the parking lot',strategy:{type:'vectorized'}}
  ]);
  await api.rebindGlobalWorldbooks(['books']);
  const status=[],calls=[],cfg={embeddings:'https://embed.example/v1/embeddings',tokenizer:'https://tokens.example/tokenize',key:'local-fixture',model:'test-model',threshold:0.25,top:1};
  const service=make(cfg,api[Symbol.for('kivotos.worldbook-index')],s=>status.push(s),async(url,init)=>{
    const payload=JSON.parse(init.body);calls.push([url,payload]);
    assert.equal(init.redirect,'error');assert.equal(init.credentials,'omit');
    if(url===cfg.tokenizer){
      assert.equal(init.headers.Authorization,undefined);assert.equal(payload.add_special,false);
      return Response.json({tokens:[11,22]});
    }
    assert.equal(url,cfg.embeddings);assert.equal(init.headers.Authorization,'Bearer local-fixture');
    assert.equal(payload.model,cfg.model);
    return Response.json({data:payload.input.map((s,index)=>({index,embedding:s==='the parking lot'?[0,1]:[1,0]})).reverse()});
  });
  assert.equal(calls.length,0);
  api[Symbol.for('kivotos.services')]={lookup:name=>name==='KivotosLoreRetrieval'?service:null};
  const hits=await library.selected(['medical care']);
  assert.deepEqual(hits.map(h=>h.content),['the infirmary']);assert.equal(calls.length,4);
  await library.selected(['medical care']);assert.equal(calls.length,4);
  await api.setLorebookSettings({budget_cap:1});assert.deepEqual(await library.selected(['medical care']),[]);
  await api.setLorebookSettings({budget_cap:2});assert.equal((await library.selected(['medical care'])).length,1);
  service.close();
});

export async function checkDisplayTemplate(source,frame=false){
  const {api,host,library}=await testLibrary(),assets={};
  runInNewContext(readFileSync(new URL('lodash.min.js',import.meta.url),'utf8'),assets);globalThis._=assets._;
  runInNewContext(readFileSync(new URL('ejs.min.js',import.meta.url),'utf8'),assets);globalThis.ejs=assets.ejs;
  const oldDocument=globalThis.document,oldWindow=globalThis.window;
  globalThis.document={createElement:()=>({remove(){}}),head:{append:s=>runInThisContext(s.text)}};
  globalThis.window={addEventListener(){},removeEventListener(){}};
  try{
    const overlays=[];const original=host.request;
    host.request=(op,data)=>{if(op==='records'&&data.kind==='display'){overlays.push(data);return Promise.resolve()}return original(op,data)};
    const literal='Assistant reply <%= this_is_plain_message_text %>';
    host.current.rows=[{id:'r',text:literal,name:'Hero',mine:false}];
    host.script={};host.current.shared={message:{r:{}}};
    Object.assign(api,{getVariables:()=>({}),getAllVariables:()=>({}),getCurrentCharacterId:()=>1,getLastMessageId:()=>0});
    const service=templateService(host,api),book=api[Symbol.for('kivotos.book-templates')];
    api[Symbol.for('kivotos.services')]={lookup:name=>name==='EjsTemplate'?service:null,owns:()=>true};
    await api.createWorldbook('pages',[
      {uid:0,name:'initial',content:'@@initial_variables\n{"status_bar":{"character_name":"Arona"},"active":true,"hakimi":{"affection":37}}',enabled:false},
      {uid:1,name:'footer',content:source,enabled:false,strategy:{type:'constant'}},
      {uid:2,name:'header',content:'@@render_before\n@@if !variables.active\nshould be hidden',enabled:false,strategy:{type:'constant'}},
      {uid:3,name:'intro',content:'@@generate_before\n@@if variables.active\nready',enabled:false,strategy:{type:'constant'}},
      {uid:4,name:'disabled',content:'@@dont_activate\nleak',strategy:{type:'constant'}},
    ]);
    await api.rebindGlobalWorldbooks(['pages']);
    await service.preload();await book.renderFloor(0);
    if(frame){
      const [card]=overlays.at(-1).frames;
      assert.match(card.html,/Affection: 37/);assert.equal(card.side,'render_after');assert.ok(card.id);assert.equal(card.title,'Collapsible Status Bar (click to show)');
      assert.equal(overlays.at(-1).text,literal);
    }else assert.equal(overlays.at(-1).text,literal+'\nName: Arona');assert.equal(overlays.at(-1).before,literal);
    assert.equal(host.current.rows[0].text,literal);
    const generation=await library.selected([literal]);
    assert.deepEqual(generation.map(r=>[r.content,r.anchor]),[['ready',{index:0}]]);
    return overlays.at(-1).text;
  }finally{globalThis.document=oldDocument;globalThis.window=oldWindow}
}

test('render decorations attach to the original bubble and stay out of the next prompt',()=>{
  return checkDisplayTemplate('@@render_after\n@@message_formatting\nName: <%- variables.status_bar.character_name %>');
});
