import test from 'node:test';
import assert from 'node:assert/strict';
import {installSlash} from './slash.mjs';
import {installContext} from './context.mjs';

function commands(){
  const maps={chat:{},global:{}},posts=[];
  const context={},api={getVariables:s=>structuredClone(maps[s.type]),replaceVariables:(v,s)=>{maps[s.type]=v},substituteMacros:s=>s.replaceAll('{{user}}','Sensei')};
  installSlash({post:(...args)=>posts.push(args),current:{user:'Sensei'}},api,context,()=>{});
  return {cmd:api.triggerSlash,api,context,maps,posts};
}
test('pipe data, double pipes, delayed branches, indexed variables and local closures',async()=>{
  const {cmd,maps,posts,context,api}=commands();
  assert.equal(await cmd('/setvar key=count 2 | /incvar count | /pass {{pipe}}'),'3');
  assert.equal(await cmd('/if left=count right=3 rule=eq else={: /incvar count :} {: /pass yes | /pass {{pipe}}! :}'),'yes!');
  assert.equal(maps.chat.count,'3');
  assert.equal(await cmd('/setglobalvar key=items ["a", "b"] | /addglobalvar key=items c | /getglobalvar index=2 items'),'c');
  assert.equal(await cmd('/let f {: /var x :} | /let x root | /:f'),'root');
  assert.equal(await cmd('/let x root | /run {: /let x child | /var x :} | /pass {{var::x}}'),'root');
  assert.equal(await cmd('/times 3 {: /incvar count | /setinput {{timesIndex}} :} | /getvar count'),'6');
  assert.deepEqual(posts.map(x=>x[1]),['0','1','2']);
  assert.equal(await cmd('/while left=count right=8 rule=lt {: /incvar count :} | /getvar count'),'8');
  assert.equal(await cmd('/if left=yes right=no rule=eq else={: /abort :} {: /pass fail :} | /setinput wrong'),undefined);
  assert.equal(await cmd('/pass unwanted || /pass'),'');
  assert.equal(await cmd('/pass "a|b" | /setvar key=x | /pass {{getvar::x}}'),'a|b');
  assert.equal(api.substituteMacros('{{user}} {{addvar::count::2}}{{getvar::count}}'),'Sensei 10');
  context.SlashCommandParser.addCommandObject(context.SlashCommand.fromProps({name:'join',aliases:['join2'],callback:(args,v)=>args.sep+v}));
  assert.equal(await cmd('/join2 sep="a b" c'),'a bc');
  context.callGenericPopup=async()=>'/setinput unexpected | literal';
  assert.equal(await cmd("/input What's next? | /pass"),'/setinput unexpected | literal');
  context.callGenericPopup=async()=>'{{incvar::count}}';
  assert.equal(await cmd('/input X | /pass {{pipe}}'),'{{incvar::count}}');
  assert.equal(maps.chat.count,'10');
  context.callGenericPopup=async()=>1002;
  assert.equal(await cmd('/buttons labels=["one", "two words"] choose'),'two words');
});
test('native settings and chat metadata survive reload and merge edits from different frames',async()=>{
  const db=new Map();
  function frame(room){
    const host={current:{room,name:'A',user:'B'},features:{storage:true},post(){},request:async(_,q)=>{
      const k=q.bucket+q.name,p=db.get(k);
      if(q.action==='read')return structuredClone(p??null);
      if((p?.revision??null)!==q.revision)throw Error('revision conflict');
      db.set(k,{value:structuredClone(q.value),revision:(p?.revision??0)+1});
    }};
    return installContext(host,{}, {},()=>{});
  }
  const a=frame('a:story'),b=frame('a:story');await Promise.all([a.ready(),b.ready()]);
  a.context.extensionSettings.demo={volume:8};b.context.extensionSettings.demo={enabled:true};
  await Promise.all([a.context.saveSettingsDebounced(),b.context.saveSettingsDebounced()]);
  await a.context.updateChatMetadata({branch:4});await b.context.updateChatMetadata({scene:'library'});
  const reloaded=frame('a:story');await reloaded.ready();
  assert.deepEqual(reloaded.context.extensionSettings.demo,{volume:8,enabled:true});
  assert.deepEqual(reloaded.context.chatMetadata,{branch:4,scene:'library'});
  assert.equal(reloaded.context,reloaded.context.getContext());
  const other=frame('a:dialogue');await other.ready();assert.deepEqual(other.context.chatMetadata,{});
  assert.deepEqual(other.context.extensionSettings.demo,{volume:8,enabled:true});
});

test('download graph includes relative JS once, distinguishes imports from comments and links native modules locally',async()=>{
  const {packageModules}=await import('./module-linker.mjs');
  const entry='https://example.org/extension/main.js';
  const modules={
    'lib/a.js':"import '../shared.js'; export {getContext} from '../../../../extensions.js';",
    'b.js':"export * from './shared.js';",
    'shared.js':'export const shared=5;'
  };
  const calls=[];
  const packaged=await packageModules(entry,"// import './never.js';\nimport './lib/a.js'; export * from './b.js'; const another=import('./shared.js');",async url=>{
    const key=url.slice(new URL('.',entry).href.length);
    assert.ok(Object.hasOwn(modules,key));calls.push(key);return modules[key];
  });
  assert.deepEqual(calls,['lib/a.js','b.js','shared.js']);
  assert.equal(packaged.files.length,4);
});

test('cached chat array follows native insertions and raw text edits target the original ID',async()=>{
  const host={current:{room:'r:story',rows:[{id:'A',text:'one'},{id:'B',text:'two'}]}};
  const api={setChatMessages:async changes=>{for(const p of changes){
    const r=host.current.rows[p.message_id];assert.equal(r.id,p.expectedNative.id);r.text=p.message;
  }}};
  const ctx=installContext(host,api,{},()=>{}).context,chat=ctx.chat;
  chat[1].mes='changed';host.current.rows.unshift({id:'C',text:'first'});
  assert.equal(chat.length,3);assert.equal(chat[2].mes,'changed');await ctx.saveChat();
  assert.deepEqual(chat.map(r=>r.mes),['first','one','changed']);
  chat[2].mes='stale';host.current.rows[2].text='another edit';
  await assert.rejects(ctx.saveChat(),/原楼层/);chat[2].mes='fixed';await ctx.saveChatConditional();
  assert.equal(chat[2].mes,'fixed');
  const held=chat[2];held.mes='again';await ctx.saveChat();held.mes='another';await ctx.saveChat();assert.equal(held.mes,'another');
});