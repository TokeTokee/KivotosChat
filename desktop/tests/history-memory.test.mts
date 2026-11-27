import {useWorkspace} from '../src/useWorkspace.ts';
import {mockIPC,clearMocks} from '@tauri-apps/api/mocks';
import assert from 'node:assert/strict';
import {test} from 'node:test';
import {historyBatches,historyPassages,historyRequest,mergeHistoryBatch,blockHistoricalSources} from '../src/historyMemory.ts';
import {emptyWorkspace,newRole,roleMemories,setRoleMemories} from '../src/model.ts';

function fixture(){
    const work=emptyWorkspace(), role=newRole('base','优香','role');
    role.messages=[{id:'m',at:5,mode:'story',mine:false,text:'看过日历了，下周五去老地方还书。'}];
    work.conversations.push(role);
    const batch=historyBatches(role,60)[0]!;
    const raw=JSON.stringify({memories:[{n:1,quote:'下周五去老地方还书',topic:'还书约定'},{n:2,quote:'不存在',topic:'无效'}]});
    return {work,role,batch,raw};
}
test('history AI output stays attributed to its speaker and repeated imports skip the same evidence',()=>{
    const {work,role,batch,raw}=fixture();
    assert.deepEqual(mergeHistoryBatch(work,role,batch,raw),{saved:1,pending:0,skipped:1,unverified:1});
    assert.equal(roleMemories(role)[0]?.text,'剧情中角色说过：下周五去老地方还书');
    assert.equal(mergeHistoryBatch(work,role,batch,raw).saved,0);
    blockHistoricalSources(role,roleMemories(role)[0]!);setRoleMemories(role,[]);
    assert.equal(mergeHistoryBatch(work,role,batch,raw).saved,0);
});
test('edited sources cannot commit, and conflicting manual memory is reviewed',()=>{
    const {work,role,batch,raw}=fixture(), source=role.messages[0]!;
    source.revoked=true;
    assert.equal(mergeHistoryBatch(work,role,batch,raw).saved,0);
    source.revoked=false;
    setRoleMemories(role,[{id:'manual',topic:'还书约定',text:'周一',pinned:true}]);
    assert.equal(mergeHistoryBatch(work,role,batch,raw).pending,1);
    assert.equal(roleMemories(role)[0]?.text,'周一');
    assert.equal(mergeHistoryBatch(work,role,batch,raw).pending,0);
});
test('historical input preserves long messages and applies the selected time window and speaker',()=>{
    const {role}=fixture(), source=role.messages[0]!;
    role.messages=Array.from({length:65},(_,i)=>({...source,id:'m'+i,text:'对话'+i}));
    role.messages.push({...source,speaker:'另一个人',text:'隐藏资料'});
    const batches=historyBatches(role,60);
    assert.equal(batches.flat().length,60);assert.equal(batches.flat()[0]?.id,'m5');
    assert.equal(historyRequest(role,batches[0]!)[1]?.content.includes('隐藏资料'),false);
    const text='🐾'.repeat(5500);
    role.messages=[{...source,text}];
    assert.equal(historyBatches(role,Infinity).flat().map(row=>row.text).join(''),text);
});

test('numbered selections resolve to source text, including its negation and original punctuation',()=>{
    const {work,role}=fixture();
    role.messages[0]!.text='你好！我不喝茶，明天也不喝。';
    const batch=historyBatches(role,60)[0]!;
    const selected=(entry:object)=>mergeHistoryBatch(work,role,batch,JSON.stringify({memories:[{topic:'饮品',n:'1',...entry}]}));
    assert.deepEqual(JSON.parse(historyRequest(role,batch)[1]!.content).messages[0].parts,['你好！','我不喝茶，明天也不喝。']);
    assert.equal(selected({s:55}).unverified,1);
    assert.equal(selected({quote:'我喝茶'}).saved,0);
    assert.equal(selected({s:2}).saved,1);
    assert.equal(roleMemories(role)[0]?.text,'剧情中角色说过：我不喝茶，明天也不喝。');
    assert.equal(selected({quote:'我不喝茶,明天也不喝。'}).unverified,0);
    const long='😀'.repeat(310)+'。';
    assert.equal(historyPassages(long).join(''),long);
    assert.ok(historyPassages(long).every(s=>s.length<=360));
});

test('selected mode gets its own latest 60 eligible source messages',()=>{
    const {role}=fixture(), row=role.messages[0]!;
    role.messages=Array.from({length:66},(_,i)=>[{...row,id:'s'+i},{...row,id:'d'+i,mode:'dialogue' as const}]).flat();
    assert.deepEqual(historyBatches(role,60,'story').flat().map(e=>e.id),Array.from({length:60},(_,i)=>'s'+(6+i)));
    assert.deepEqual(historyBatches(role,60,'dialogue').flat().map(e=>e.id),Array.from({length:60},(_,i)=>'d'+(6+i)));
    assert.equal(historyBatches(role,Infinity).flat().length,132);
});

test('omitted passage number only resolves a single unambiguous original',()=>{
    const {work,role,batch}=fixture();
    const run=(rows:typeof batch,extra:object)=>mergeHistoryBatch(work,role,rows,JSON.stringify({memories:[{n:1,topic:'还书',...extra}]}));
    assert.equal(run(batch,{s:0}).unverified,1);
    assert.equal(run(batch,{quote:'明天放假'}).unverified,1);
    assert.equal(run(batch,{}).saved,1);
    assert.equal(roleMemories(role)[0]?.text,'剧情中角色说过：'+role.messages[0]!.text);
    role.messages[0]!.text='先回家。明天还书。';
    assert.equal(run(historyBatches(role,60)[0]!,{}).unverified,1);
});

test('review reports a bounded source index, passage or unmatched quotation and keeps verified evidence',()=>{
  const {work,role,batch}=fixture(), reasons:string[]=[];
  const rows=[{n:4,s:1},{n:1,s:88},{n:1,quote:'无此原文'},{n:1,s:1}].map(r=>({...r,topic:'还书'}));
  const counts=mergeHistoryBatch(work,role,batch,JSON.stringify({memories:rows}),r=>reasons.push(r));
  assert.equal(counts.saved,1);assert.equal(counts.unverified,3);
  assert.match(reasons[0]!,/候选 1 · 消息编号/);assert.match(reasons[1]!,/有效段号/);assert.match(reasons[2]!,/引文/);
  assert.equal(mergeHistoryBatch(work,role,batch,'{"memories":[]}',r=>assert.fail(r)).unverified,0);
});

test('history repair pauses only its role and resumes at the first failed batch',async()=>{
  Object.defineProperty(globalThis,'window',{configurable:true,value:{}});
  const vm=useWorkspace(),work=emptyWorkspace(),role=newRole('base','甲'),other=newRole('base','乙');
  role.messages=Array.from({length:33},(_,i)=>({id:'m'+i,at:i+1,mode:'dialogue',mine:true,text:'第'+i+'条还书记载。'}));
  other.messages=[{id:'other',at:1,mode:'dialogue',mine:true,text:'周五游泳。'}];
  work.conversations.push(role,other);work.defaultProvider='fixture';work.providers=[{id:'fixture',name:'fixture',model:'fixture',hasKey:true,base:'http://localhost'}];
  vm.data.value=work;vm.ready.value=true;
  const requests:string[]=[];
  mockIPC((cmd,args)=>{
    if(cmd==='save_workspace')return;
    assert.equal(cmd,'generate_reply');
    const msg=(args as {messages:{content:string}[]}).messages;requests.push(msg[msg.length-1]!.content);
    return JSON.stringify({memories:requests.length===2 || requests.length===3?[{n:999,s:1,topic:'约定'}]:[{n:1,s:1,topic:'约定'}]});
  });
  try{
    await vm.rebuildHistory([role.id,other.id],60);
    const state=vm.historyProgress.value.find(r=>r.id===role.id)!;
    assert.match(state.status,/第 2 批复核失败.*消息编号/);assert.equal(state.done,1);
    assert.equal(vm.historyProgress.value.find(r=>r.id===other.id)?.status,'完成');assert.equal(requests.length,4);
    await vm.resumeHistory();
    assert.equal(requests.length,5);assert.equal(state.done,2);assert.equal(state.status,'完成');
    assert.deepEqual(JSON.parse(requests[4]!).messages.map((row:{text:string})=>row.text),['第32条还书记载。']);
  }finally{clearMocks();}
});

test('memory rebuild keeps verified batches when device sync replaces the workspace during a model call',async()=>{
  Object.defineProperty(globalThis,'window',{configurable:true,value:{}});
  const vm=useWorkspace(),work=emptyWorkspace(),role=newRole('base','阿罗娜');
  role.messages=Array.from({length:34},(_,i)=>({id:'msg'+i,at:i+1,mine:true,mode:'dialogue',text:'记录第'+i+'次约定。'}));
  work.conversations.push(role);work.defaultProvider='mock';work.providers=[{id:'mock',name:'mock',model:'mock',hasKey:true,base:'http://localhost'}];
  vm.data.value=work;vm.ready.value=true;
  let batches=0;
  mockIPC(async(cmd)=>{
    if(cmd==='save_workspace')return;
    assert.equal(cmd,'generate_reply');
    const copy=JSON.parse(JSON.stringify(vm.data.value));
    copy.conversations[0].bio='同步简介 '+(++batches);
    await vm.applySyncedWorkspace(copy);
    return JSON.stringify({memories:[{n:1,s:1,topic:'约定'+batches}]});
  });
  try{
    await vm.rebuildHistory([role.id],60);
    assert.equal(vm.historyProgress.value[0]!.status,'完成');
    assert.equal(batches,2);
    assert.equal(vm.data.value.conversations[0]!.bio,'同步简介 2');
    assert.equal(roleMemories(vm.data.value.conversations[0]!).length,2);
  }finally{clearMocks();}
});

test('long history and recalled memory are compacted without changing their sources',async()=>{
    const {compactDialogueHistory}=await import('../src/promptCompaction.ts');
    const {compactRecallText}=await import('../src/memoryRecall.ts');
    const role=newRole('base','同伴','role');
    role.messages=Array.from({length:40},(_,i)=>({id:'m'+i,at:i,text:'第'+i+'段'+ '很长的一段话'.repeat(70),mine:i%2===0,mode:'dialogue'}));
    const result=compactDialogueHistory(role.messages,true,'我','同伴');
    assert.equal(result.recent.length,12);
    assert.equal(result.recent[0]?.id,'m28');assert.match(result.excerpt,/第27段/);
    assert.equal(compactDialogueHistory(role.messages,false,'我','同伴').recent.length,36);assert.equal(role.messages.length,40);
    const text='老师确认安排。'+'花园里的小路石阶铺得很整齐。'.repeat(28)+'约定周三在北门见面。灯光逐渐暗了下来。如果下雨需要重新商量。';
    const short=compactRecallText(text,'北门见面');assert.ok(short.length<text.length);assert.match(short,/约定周三在北门见面/);assert.ok(short.endsWith('如果下雨需要重新商量。'));
});
