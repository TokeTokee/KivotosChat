import test from 'node:test';
import assert from 'node:assert/strict';
import {activate} from './runtime.mjs';

function fixture(){
  let changed, incoming;
  const calls=[];
  const rows=[{id:'u1',mine:true,name:'Sensei',text:'到门口了'},{id:'r1',mine:false,name:'阿罗娜',text:'我来接你'}];
  const root={replaceChildren(){},append(){}};
  globalThis.document={querySelector:()=>root};
  const current={room:'role:dialogue',rows,user:'Sensei',name:'阿罗娜',persona:'角色设定',shared:{}};
  activate({current,script:{id:'test',data:{initial:1}},post:(...args)=>calls.push(args),
    request:async(type,body)=>{calls.push([type,body]);return '模拟结果'},
    onChange:f=>changed=f,onEvent:f=>incoming=f});
  return {current,calls,changed,incoming};
}

test('ranges, role filters and local variables follow the original message after reorder',()=>{
  const {current}=fixture();
  assert.deepEqual(getChatMessages('0-{{lastMessageId}}',{role:'assistant'}).map(r=>r.message),['我来接你']);
  replaceVariables({visited:true},{type:'message',message_id:-1});
  current.rows.reverse();
  assert.deepEqual(getVariables({type:'message',message_id:0}),{visited:true});
  assert.deepEqual(getChatMessages(0)[0].data,{visited:true});
  assert.deepEqual(getVariables({type:'character'}),{});
  assert.deepEqual(updateVariablesWith(v=>({...v,level:1}),{type:'script'}),{initial:1,level:1});
  assert.throws(()=>getVariables({type:'message',message_id:9}));
});

test('native model transport observes prompt order and returns a string without creating a message',async()=>{
  const {calls,current}=fixture();
  const answer=await generateRaw({user_input:'下一步',ordered_prompts:['char_description','chat_history',{role:'system',content:'简短回答'},'user_input']});
  assert.equal(answer,'模拟结果');
  assert.deepEqual(calls.find(([type])=>type==='generate')[1].messages.map(m=>m.content),['角色设定','到门口了','我来接你','简短回答','下一步']);
  assert.equal(current.rows.length,2);
  const chunks=[];eventOn(iframe_events.STREAM_TOKEN_RECEIVED_INCREMENTALLY,(text,id)=>chunks.push([text,id]));
  await generate({should_stream:true,generation_id:'test',overrides:{scenario:'咖啡厅'},injects:[{position:'in_chat',depth:1,role:'system',content:'补充'}]});
  assert.deepEqual(chunks,[['模拟结果','test']]);
  assert.deepEqual(calls.at(-1)[1].messages.map(m=>m.content),['角色设定','咖啡厅','到门口了','补充','我来接你']);
  await assert.rejects(()=>generate({image:'file.jpg'}),/未适配/);
});

test('once, removals and cross-script delivery',async()=>{
  const {current,changed,calls,incoming}=fixture();
  let count=0;eventOnce(tavern_events.MESSAGE_RECEIVED,()=>count++);
  const next={...current,rows:[...current.rows,{id:'r2',name:'阿罗娜',text:'在这里',mine:false}]};
  await changed(current,next);await changed(current,next);
  assert.equal(count,1);
  let n=0;const fn=x=>{n+=x};eventOn('custom',fn);
  await eventEmit('custom',2);await incoming('custom',3);assert.equal(n,5);
  assert.deepEqual(calls.at(-1),['event',{name:'custom',args:[2]}]);
  eventClearListener(fn);await incoming('custom',1);assert.equal(n,5);
});

test('hidden messages retain floor numbers and stay outside generation, narrator stays system',async()=>{
  const {current,calls}=fixture();
  current.rows[0].hidden=true;
  current.rows.push({id:'n',text:'场景变化',system:true,hidden:false,mine:false,name:'旁白'});
  assert.deepEqual(getChatMessages('0-2',{hide_state:'hidden'}).map(r=>r.message_id),[0]);
  assert.deepEqual(getChatMessages('0-2',{hide_state:'unhidden'}).map(r=>r.message_id),[1,2]);
  assert.deepEqual(getChatMessages('0-2',{role:'system'}).map(r=>r.name),['旁白']);
  await generateRaw({ordered_prompts:['chat_history']});
  assert.deepEqual(calls.at(-1)[1].messages.map(m=>[m.role,m.content]),[['assistant','我来接你'],['system','场景变化']]);
});
