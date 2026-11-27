import test from 'node:test';
import assert from 'node:assert/strict';
import {activate} from './runtime.mjs';
import {installCustomModel} from './custom-model.mjs';
import {createExtensionVault} from '../../src/chatExtensionVault.js';
import {hasChatPrompts,listenChatPrompts,withChatPrompts} from '../../src/chatExtensionPrompts.ts';

async function fixture(records=new Map()){
  const posts=[],rows=[{id:'a',mine:false,text:'一楼',name:'测试'}];
  const root={replaceChildren(){},append(){}};
  globalThis.document={querySelector:()=>root};
  let prepare,recChanges=0;
  const current={room:'c:dialogue',name:'测试',user:'用户',rows,shared:{}};
  const host={script:{id:'case',info:'original'},current,features:{storage:true},onChange(){},onEvent(){},onPrepare:f=>prepare=f,post:(...x)=>posts.push(x),
    acceptRows:newRows=>{current.rows=newRows},
    async request(type,q){
      if(type==='records'&&q.kind==='messages'){recChanges++;
        const next=structuredClone(current.rows);
        for(const change of q.changes){const r=next.find(r=>r.id===change.id);if(!r||r.text!==change.before)throw Error('mismatch');r.text=change.text}
        return {rows:next};
      }
      if(type!=='storage')throw Error('unexpected '+type);
      const key=JSON.stringify([q.bucket,q.name]),previous=records.get(key);
      if(q.action==='read')return structuredClone(previous??null);
      if('revision'in q && q.revision!==(previous?.revision??null))throw Error('conflict');
      if(q.action==='remove')return records.delete(key);
      const result={revision:(previous?.revision??0)+1,value:structuredClone(q.value)};
      records.set(key,result);return {revision:result.revision};
    }};
  await activate(host);
  return {api:globalThis.TavernHelper,prepare,posts,records,host,mutations:()=>recChanges};
}

test('no extension, wrong room and detached listener preserve native array identity',async()=>{
  const original=[{role:'user',content:'hello'}];
  assert.equal(hasChatPrompts('uninstalled'),false);
  assert.equal(await withChatPrompts('uninstalled',original),original);
  const off=listenChatPrompts('live',async()=>[{key:'p',role:'system',content:'added',depth:0}]);
  const remove=listenChatPrompts('live',async()=>{throw Error('script failed')});
  try{
    assert.equal(await withChatPrompts('uninstalled',original),original);
    assert.deepEqual((await withChatPrompts('live',original)).map(m=>m.content),['hello','added']);
  }finally{remove();off()}
  assert.equal(await withChatPrompts('live',original),original);
  const vault=createExtensionVault('unused');vault.close();
});

test('named worldbook selective and recursive activation, one-shot and generation listener',async()=>{
  const {api,prepare,posts}=await fixture();
  await api.createWorldbook('archive',[{name:'first',content:'trigger-2',strategy:{type:'selective',keys:['start']}},
    {name:'two',content:'extra',strategy:{type:'selective',keys:['trigger-2']}}]);
  await api.rebindGlobalWorldbooks(['archive']);
  assert.deepEqual((await prepare(['nothing'])).map(x=>x.content),[]);
  api.injectPrompts([{id:'key',position:'none',depth:0,role:'system',content:'start'}],{once:true});
  assert.deepEqual((await prepare(['nothing'])).map(x=>x.content),['trigger-2','extra']);
  assert.deepEqual(await prepare(['nothing']),[]);
  await api.deleteWorldbook('archive');
  assert.deepEqual(api.getGlobalWorldbookNames(),[]);
  api.eventOnce(tavern_events.GENERATION_AFTER_COMMANDS,()=>api.injectPrompts([{id:'from-event',position:'in_chat',depth:0,role:'assistant',content:'once'}],{once:true}));
  assert.deepEqual((await prepare(['x'])).map(x=>x.content),['once']);
  assert.equal(posts.filter(([type])=>type==='promptHooks').at(-1)[1],false);
});

test('candidate selection survives extension restart and writes selected content into the native row',async()=>{
  const first=await fixture(),{api,records}=first;
  await api.setChatMessages([{message_id:0,swipes:['一楼','二号'],swipe_id:1,extra:{tag:3},swipes_data:[{}, {n:2}]}]);
  assert.equal(first.host.current.rows[0].text,'二号');assert.equal(first.mutations(),1);
  const second=await fixture(records);second.host.current.rows[0].text='二号';
  const row=second.api.getChatMessages(0,{include_swipes:true})[0];assert.equal(row.swipe_id,1);assert.deepEqual(row.swipes,['一楼','二号']);assert.equal(row.extra.tag,3);
  await second.api.setChatMessages([{message_id:0,swipe_id:0}]);assert.equal(second.host.current.rows[0].text,'一楼');
  await assert.rejects(second.api.setChatMessages([{message_id:0,swipe_id:9}]));
  assert.equal(second.host.current.rows[0].text,'一楼');
});

test('catalog versions, scoped regex replacement and files persist independently',async()=>{
  const {api,records}=await fixture();
  const name='test-preset',p=api.getPreset('in_use');p.settings.temperature=.3;
  await api.createPreset(name,p);await api.setPreset(name,{settings:{should_stream:true}});
  assert.deepEqual(api.getPreset(name).settings,{temperature:.3,should_stream:true});
  const regex={id:'a',enabled:true,find_regex:'/tag:(\\w+)/g',replace_string:'[$1]',source:{ai_output:true},destination:{prompt:true},min_depth:1};
  await api.replaceTavernRegexes([regex],{type:'character',name:'current'});
  assert.equal(api.formatAsTavernRegexedString('tag:x','ai_output','prompt',{depth:0}),'tag:x');
  assert.equal(api.formatAsTavernRegexedString('tag:x','ai_output','prompt',{depth:2}),'[x]');
  await api.uploadTavernFile('a.bin','AP8=');
  const second=await fixture(records);assert.deepEqual([...new Uint8Array(await (await second.api.getTavernFile('a.bin')).arrayBuffer())],[0,255]);
  assert.equal(second.api.getTavernRegexes({type:'character'}).length,1);
  assert.ok(await second.api.deleteTavernFile('a.bin'));assert.equal((await second.api.getTavernFile('a.bin')).status,404);
});

test('custom HTTPS transport translates schema, isolated credentials, tools, stream chunks and cancellation',async t=>{
  const api={},custom=installCustomModel(api),calls=[];
  const completions={choices:[{message:{content:'ok'}}]};
  const mock=t.mock.method(globalThis,'fetch',async(url,o)=>{calls.push({url:String(url),o});return Response.json(completions)});
  const cfg={custom_api:{apiurl:'https://fixture.invalid/v1',key:'fixture-key',model:'demo'},json_schema:{name:'x',value:{type:'object'}}};
  assert.equal(await custom(cfg,[{role:'user',content:'hi'}],undefined,()=>{}),'ok');
  assert.equal(calls[0].url,'https://fixture.invalid/v1/chat/completions');assert.equal(calls[0].o.credentials,'omit');
  assert.equal(JSON.parse(calls[0].o.body).response_format.json_schema.strict,true);
  const stream=[{choices:[{delta:{content:'甲',tool_calls:[{index:0,id:'1',function:{name:'sum',arguments:'{'}}]}}]},
    {choices:[{delta:{content:'乙',tool_calls:[{index:0,function:{arguments:'}'}}]},finish_reason:'tool_calls'}]}].map(p=>'data: '+JSON.stringify(p)+'\r\n\r\n').join('')+'data: [DONE]\n\n';
  mock.mock.mockImplementation(async()=>new Response(stream));
  const chunks=[],result=await custom({...cfg,json_schema:undefined,should_stream:true,tools:[{type:'function',function:{name:'sum'}}]},[],undefined,v=>chunks.push(v));
  assert.deepEqual(chunks,['甲','乙']);assert.equal(result.tool_calls[0].function.arguments,'{}');
  mock.mock.mockImplementation(async(_url,o)=>{o.signal.throwIfAborted();return new Response()});
  await assert.rejects(custom(cfg,[],AbortSignal.abort(),()=>{}),{name:'AbortError'});
});

test('active persona changes macros and generation, survives restart and detaches on deletion',async()=>{
  const {api,prepare,records}=await fixture();
  assert.equal(api.getCurrentPersonaName(),'用户');
  await api.createPersona('访客',{description:'藏书管理员',connections:[{type:'character',id:'c'}]});
  assert.equal(api.substituteMacros('{{user}}'),'访客');
  assert.equal((await prepare(['hi']))[0].content,'当前用户：访客\n藏书管理员');
  const second=await fixture(records);
  assert.equal(second.api.getCurrentPersonaId(),'访客.png');
  await second.api.updatePersonaWith('current',p=>({...p,description:'阅览室值班'}));
  assert.match((await second.prepare(['hi']))[0].content,/阅览室值班/);
  await second.api.deletePersona('current');
  assert.equal(second.api.getCurrentPersonaName(),'用户');
  assert.deepEqual(await second.prepare(['hi']),[]);
});

test('global lorebook scan, exact matching, recursion and persistence reach selection',async()=>{
  const {api,records,prepare}=await fixture();
  await api.createWorldbook('archive',[
    {content:'Beta',strategy:{type:'selective',keys:['Alpha']}},
    {content:'inside',strategy:{type:'selective',keys:['Beta']}}
  ]);
  await api.setLorebookSettings({selected_global_lorebooks:['archive'],scan_depth:1,recursive:false,case_sensitive:true,match_whole_words:true});
  assert.deepEqual(await prepare(['Alpha','AlphaZ alpha']),[]);
  assert.deepEqual((await prepare(['Alpha!'])).map(x=>x.content),['Beta']);
  await api.setLorebookSettings({recursive:true});
  const next=await fixture(records);
  assert.deepEqual((await next.prepare(['Alpha!'])).map(x=>x.content),['Beta','inside']);
  await assert.rejects(next.api.setLorebookSettings({scan_depth:-1}));
  assert.equal(next.api.getLorebookSettings().scan_depth,1);
});
