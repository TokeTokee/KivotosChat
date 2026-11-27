import assert from 'node:assert/strict';
import {test} from 'node:test';
import {StageBatchSizing,chapterRanges,readingDelay,readStagePrefs} from '../src/stageReading.ts';
import {mockIPC,clearMocks} from '@tauri-apps/api/mocks';
import {emptyWorkspace,newRole,readDesktopBackup,branchWorld} from '../src/model.ts';
import {lastStory,validateStage} from '../src/storyStage.ts';
import {queuedBeats,readChapter,readRoute,routeWire} from '../src/linearStage.ts';
import {useWorkspace} from '../src/useWorkspace.ts';
import {portableExport,portableImport} from '../src/deviceSync.ts';
function script(prefix='初稿'){
  return {beats:['招呼','提问','回应','落幕'].map((line,i)=>({
    v:1,place:'图书馆',backdrop:'library',speaker:'向导',mood:'calm',line:prefix+line,narration:'她翻开书。',
    choices:i===1?['先看目录。','从结尾看。']:[],reactions:i===1?['好，我翻到第一页。','那先看最后一页。']:[]
  }))};
}
test('nested player choice becomes a real checkpoint without casting or speaking for the player',()=>{
  const rows=script().beats.map(b=>({...b,onStage:['向导','Sensei'],choices:[],reactions:[]}));
  const marker={...rows[1],speaker:'Sensei',line:'玩家尚未选这句。',choices:[
    {line:'看地图。',reactions:['向导：我来展开。']},{line:'请介绍。',reactions:['向导:我们从这里开始。']}
  ]};
  const encode=(middle:unknown)=>JSON.stringify({beats:[...rows.slice(0,2),middle,...rows.slice(2)]});
  const beats=readChapter(encode(marker),1,['向导']);
  assert.equal(beats.length,4);
  assert.ok(!beats.some(b=>JSON.stringify(b).includes('玩家尚未选这句')));
  beats.forEach(b=>validateStage(b.frame,['向导'],'图书馆'));
  const choice=beats[1]!,route={anchor:'a',total:4,reactions:choice.reactions,remaining:beats.slice(2)};
  const play=(i:number)=>queuedBeats(route,'a',choice.frame,'choice',choice.frame.choices[i]!)!;
  assert.deepEqual(play(0).map(b=>b.frame.line),['我来展开。','初稿落幕']);
  assert.deepEqual(play(1).map(b=>b.frame.line),['我们从这里开始。','初稿落幕']);
  assert.throws(()=>readChapter(encode({...marker,onStage:['Sensei','陌生人']}),1,['向导']),/陌生人/);
  assert.throws(()=>readChapter(encode({...marker,choices:[]}),1,['向导']),/玩家/);
  assert.throws(()=>readChapter(encode({...marker,reactions:['不匹配','另一条']}),1,['向导']),/不一致/);
  const real=readChapter(encode(marker),1,['Sensei','向导']);
  assert.equal(real[2]!.frame.speaker,'Sensei');
  assert.equal(real.length,5);
});
test('each requested chapter length validates its actual output and device reading settings recover valid defaults',()=>{
  for(const level of [0,1,2] as const){
    const [,maximum]=chapterRanges[level];
    for(let count=3;count<=29;count++){
      const sample=script().beats;
      const beats=Array.from({length:count},(_,n)=>sample[Math.min(n,3)]);
      const decode=()=>readChapter(JSON.stringify({beats}),level);
      if(count>maximum)assert.throws(decode);else assert.equal(decode().length,count);
    }
  }
  assert.deepEqual(readStagePrefs({length:8,speed:0,size:2}),{length:1,speed:0,reveal:1,size:2,prefetch:10,minLines:30,maxLines:40,flash:false});
  assert.equal(readStagePrefs({prefetch:0}).prefetch,0);
  assert.equal(readStagePrefs({prefetch:999}).prefetch,30);
  assert.ok(readingDelay(40,2)<readingDelay(40,1)&&readingDelay(40,1)<readingDelay(40,0));
});
test('both choices change only the next line; invalid chapters and old anchors are rejected',()=>{
  const chapter=readChapter(JSON.stringify(script()));
  const choice=chapter[1]!;
  const r={anchor:'turn',total:4,reactions:choice.reactions,remaining:chapter.slice(2)};
  const left=queuedBeats(r,'turn',choice.frame,'choice',choice.frame.choices[0]!)!;
  const right=queuedBeats(r,'turn',choice.frame,'choice',choice.frame.choices[1]!)!;
  assert.notEqual(left[0]!.frame.line,right[0]!.frame.line);
  assert.deepEqual(left.slice(1),right.slice(1));
  assert.deepEqual(queuedBeats(r,'turn',choice.frame,'write',choice.frame.choices[0]!),undefined);
  assert.throws(()=>queuedBeats(r,'older',choice.frame,'choice','先看目录。'));
  assert.throws(()=>queuedBeats(r,'turn',choice.frame,'next',''));
  assert.throws(()=>queuedBeats(r,'turn',choice.frame,'auto',''));
  assert.throws(()=>queuedBeats(undefined,'end',choice.frame,'auto',''));
  assert.throws(()=>readChapter(JSON.stringify({beats:script().beats.slice(0,2)})));
  assert.throws(()=>readChapter(JSON.stringify({beats:script().beats.map(b=>({...b,reactions:[]}))})));
  assert.deepEqual(readRoute(routeWire(r)),r);
});
test('a late chapter cannot attach after leaving and returning to the same story',async()=>{
  Object.defineProperty(globalThis,'window',{configurable:true,value:{}});
  const vm=useWorkspace(),room=newRole('base','向导'),work=emptyWorkspace();
  work.conversations.push(room);
  work.selectedConversation=room.id;
  work.providers=[{id:'test',base:'http://localhost',model:'fixture',name:'test',hasKey:true}];
  work.defaultProvider='test';
  work.mode='story';
  vm.data.value=work;
  vm.ready.value=true;
  let requests=0;
  mockIPC(name=>{
    if(name!=='generate_reply')throw Error(name);
    requests++;
    vm.data.value.mode='dialogue';
    vm.data.value.mode='story';
    return JSON.stringify(script());
  });
  try{
    await assert.rejects(vm.performStage('','','','linear','next'),/场景已变化/);
    assert.equal(vm.selected.value!.messages.length,0);
    assert.equal(vm.selected.value!.stageRoute,undefined);
    vm.data.value.mode='dialogue';
    await assert.rejects(vm.performStage('','','','linear','next'),/手机对话/);
    assert.equal(requests,1);
  }finally{clearMocks();}
});
test('linear playback persists its place, replaces unread lines on explicit input and can resume without a model call',async()=>{
  Object.defineProperty(globalThis,'window',{configurable:true,value:{}});
  const work=emptyWorkspace(),room=newRole('base','向导');
  work.providers=[{id:'test',base:'http://localhost',model:'fixture',name:'test',hasKey:true}];work.defaultProvider='test';
  work.conversations.push(room);work.mode='story';work.selectedConversation=room.id;work.reviewSettings={facts:false,mode:false};
  const vm=useWorkspace();vm.data.value=work;vm.ready.value=true;
  let raw=JSON.stringify(script()),modelCalls=0;
  const inputs:string[]=[];
  mockIPC((name,args)=>{
    if(name==='save_workspace')return;
    if(name==='generate_reply'){modelCalls++;inputs.push(JSON.stringify(args));return raw;}
    throw Error(name);
  });
  const selected=()=>vm.selected.value!;
  const play=(action:'write'|'next'|'choice',speech='',note='')=>vm.performStage(speech,note,lastStory(selected().messages)?.id??'','linear',action);
  try{
    await play('next');assert.equal(selected().messages.length,1);
    assert.ok(!JSON.stringify(selected().messages).includes('初稿落幕'));
    await play('next');assert.equal(modelCalls,1);
    const latest=selected().stageRoute;
    const restored=readDesktopBackup(JSON.parse(JSON.stringify(vm.data.value)));
    assert.deepEqual(restored.conversations[0]!.stageRoute,latest);
    const other=emptyWorkspace();portableImport(other,portableExport(vm.data.value));
    assert.deepEqual(other.conversations[0]!.stageRoute,latest);
    branchWorld(other,'分支',true,true);assert.equal(other.conversations.at(-1)!.stageRoute,undefined);
    await play('choice','从结尾看。');assert.equal(modelCalls,1);
    assert.equal(lastStory(selected().messages)?.stage?.line,'那先看最后一页。');
    const snapshot=JSON.stringify(selected().stageRoute);
    raw='{}';await assert.rejects(play('write','自由回答','换一段'));
    assert.equal(JSON.stringify(selected().stageRoute),snapshot);
    raw=JSON.stringify(script('新稿'));await play('write','自由回答','换一段');
    assert.ok(!JSON.stringify(selected().stageRoute).includes('初稿'));
    assert.ok(!inputs.at(-1)!.includes('初稿落幕'));
    assert.deepEqual(selected().messages.filter(m=>m.mine).map(m=>m.text),['从结尾看。','自由回答']);
    await play('next');await play('choice','先看目录。');await play('next');assert.equal(modelCalls,3);
    assert.equal(lastStory(selected().messages)?.stage?.line,'新稿落幕');
    await play('next');assert.equal(modelCalls,4);assert.equal(selected().stageRoute?.remaining.length,3);
  }finally{clearMocks();}
});

test('compact forty-line chapter inherits scenery until it changes and honors a custom ceiling',()=>{
  const doc={scene:{place:'图书馆',backdrop:'library',onStage:['向导']},
    beats:Array.from({length:40},(_,i)=>({speaker:'向导',line:'第'+i+'句',...(i===5?{choices:['窗边','里侧'],reactions:['请坐。','这边。']}:{}),
      ...(i===25?{place:'咖啡厅',backdrop:'cafe'}:{})}))};
  const beats=readChapter(JSON.stringify(doc),1,['向导'],[],40);
  assert.equal(beats.length,40);assert.equal(beats[24]?.frame.place,'图书馆');assert.equal(beats[39]?.frame.place,'咖啡厅');
  assert.throws(()=>readChapter(JSON.stringify(doc),1,['向导'],[],39));
  assert.equal(readStagePrefs({minLines:32,maxLines:39,flash:true}).flash,true);
});

test('a separate opening direction and an inherited cast survive a compact batch',()=>{
  const wire={"scene":{"place":"资料室","onStage":["向导"]},"beats":[{"speaker":"旁白","line":"雨停了。"},{"speaker":"向导","line":"进来吧。","narration":null},{"speaker":"访客","line":"看哪本？","mood":"疑惑","choices":["红的。","蓝的。"],"reactions":["拿好了。","放桌上了。"]},{"speaker":"访客","line":"书在这里。"}]};
  const beats=readChapter(JSON.stringify(wire),1,['向导','访客']);
  assert.equal(beats[0]!.frame.narration,'雨停了。');
  assert.equal(beats[1]!.frame.mood,'calm');
  assert.deepEqual(beats[2]!.frame.onStage,['向导','访客']);
  assert.deepEqual(beats[1]!.reactions,['拿好了。','放桌上了。']);
  assert.throws(()=>readChapter(JSON.stringify(wire),1,['向导']));
});

test('a provider length stop regenerates one shorter playable chapter and keeps its prefetch short',async()=>{
  Object.defineProperty(globalThis,'window',{configurable:true,value:{}});
  const work=emptyWorkspace(),room=newRole('base','向导');
  work.providers=[{id:'local',base:'http://localhost',model:'fixture',name:'test',hasKey:true}];
  work.defaultProvider='local';work.mode='story';work.selectedConversation=room.id;work.conversations.push(room);
  const vm=useWorkspace();vm.data.value=work;vm.ready.value=true;
  const calls:{messages:{content:string}[];stageLines:number}[]=[];
  const script={scene:{place:'咖啡厅',onStage:['向导']},beats:[
    ['向导','进来吧。'],{speaker:'向导',line:'坐哪里？',choices:['窗边。','里面。'],reactions:['我开一点窗。','里面安静些。']},['向导','跟我来。']
  ]};
  mockIPC((name,args)=>{
    if(name==='save_workspace'||name==='cancel_reply')return;
    if(name!=='generate_reply')throw Error(name);
    calls.push(args as typeof calls[number]);
    if(calls.length===1)throw 'STAGE_OUTPUT_LENGTH';
    return JSON.stringify(script);
  });
  const target=(n:number)=>JSON.parse(calls[n]!.messages.at(-1)!.content).targetLines;
  try{
    await vm.performStage('','','','linear','next');
    assert.deepEqual(target(0),[30,40]);assert.deepEqual(target(1),[15,20]);
    assert.deepEqual(calls[0]!.messages.slice(0,-1),calls[1]!.messages.slice(0,-1));
    assert.equal(calls[0]!.stageLines,40);assert.equal(calls[1]!.stageLines,40);
    const live=vm.selected.value!;
    assert.deepEqual(live.messages.map(m=>m.stage?.line),['进来吧。']);
    assert.deepEqual(live.stageRoute!.remaining[0]!.reactions,['我开一点窗。','里面安静些。']);
    await vm.performStage('','',live.stageRoute!.anchor,'linear','prefetch');
    assert.deepEqual(target(2),[15,20]);assert.equal(calls.length,3);
    assert.equal(live.messages.length,1);
    for(const broken of [[null,'话'],['向导',''],['向导','话',{}]]){
      assert.throws(()=>readChapter(JSON.stringify({...script,beats:[broken,...script.beats.slice(1)]})),/简写/);
    }
  }finally{clearMocks();}
});
test('length recovery stops after one retry, respects cancellation and never retries a timeout',async()=>{
  const budget=new StageBatchSizing(30,40),seen:number[][]=[];
  await assert.rejects(budget.request(()=>{},async target=>{seen.push(target);throw Error('STAGE_OUTPUT_LENGTH');}),/15～20/);
  assert.deepEqual(seen,[[30,40],[15,20]]);
  await assert.rejects(budget.request(()=>{},async target=>{seen.push(target);throw Error('timeout');}),/timeout/);
  assert.deepEqual(seen,[[30,40],[15,20],[7,10]]);
  let count=0;
  await assert.rejects(budget.request(()=>{throw Error('cancelled');},async()=>{count++;throw 'STAGE_OUTPUT_LENGTH';}),/cancelled/);
  assert.equal(count,1);
  const minimum=new StageBatchSizing(3,3);count=0;
  await assert.rejects(minimum.request(()=>{},async()=>{count++;throw 'STAGE_OUTPUT_LENGTH';}),/3 句/);
  assert.equal(count,1);
});

test('an unfinished background script can be retried during playback and a ready batch crosses the boundary',async()=>{
  Object.defineProperty(globalThis,'window',{configurable:true,value:{}});
  const work=emptyWorkspace(),room=newRole('base','向导'),vm=useWorkspace();
  work.providers=[{id:'local',base:'http://localhost',model:'fixture',name:'test',hasKey:true}];
  work.defaultProvider='local';work.mode='story';work.selectedConversation=room.id;work.conversations.push(room);
  work.reviewSettings={facts:false,mode:false};
  vm.data.value=work;vm.ready.value=true;
  const queries:any[]=[],broken='{"scene":{"place":"图书馆","onStage":["向导"]},"beats":[{"narration":"灯亮了。"},["向导","第一句。"],["向导","第二句。"],["向导","第三句。"]';
  let release:()=>void=()=>{};
  mockIPC(async(name,args)=>{
    if(name==='save_workspace'||name==='cancel_reply')return;
    assert.equal(name,'generate_reply');
    queries.push(JSON.parse((args as any).messages.at(-1).content));
    const n=queries.length;
    if(n===2)await new Promise<void>(resolve=>{release=resolve;});
    if(n===2 || n===3)return broken;
    return JSON.stringify(script('段'+n));
  });
  const live=()=>vm.selected.value!,play=(action:'next'|'choice'|'prefetch'|'retryPrefetch',line='')=>
    vm.performStage(line,'',lastStory(live().messages)?.id??'','linear',action);
  const settled=()=>new Promise<void>(resolve=>setTimeout(resolve,0));
  try{
    await play('next');const head=live().stageRoute!.batch!;
    await play('prefetch');assert.match(vm.stageBufferInfo(head)!.label,/正在准备/);
    await play('next');await play('prefetch');assert.equal(queries.length,2);
    release();await settled();assert.ok(vm.stageBufferInfo(head)!.issue!.includes('解析'));
    assert.deepEqual(queries[2].targetLines,[15,20]);assert.ok(queries[2].rewrite);
    assert.deepEqual(live().messages.map(m=>m.stage?.line),['段1招呼','段1提问']);
    await play('retryPrefetch');await settled();
    assert.match(vm.stageBufferInfo(head)!.label,/已备两批/);
    assert.deepEqual(queries[3].targetLines,[30,40]);
    await play('choice','先看目录。');await play('next');await play('next');
    assert.equal(lastStory(live().messages)?.stage?.line,'段4招呼');
    assert.equal(queries.length,5);
  }finally{clearMocks();}
});

test('fast opening reserves a normal full-size sequel without changing reading settings',async()=>{
  Object.defineProperty(globalThis,'window',{configurable:true,value:{}});
  const work=emptyWorkspace(),room=newRole('base','向导');
  work.defaultProvider='test';work.providers=[{id:'test',base:'http://localhost',model:'fixture',name:'fixture',hasKey:true}];
  work.conversations.push(room);work.mode='story';work.selectedConversation=room.id;
  const vm=useWorkspace();vm.data.value=work;vm.ready.value=true;
  const targets:number[][]=[];
  mockIPC((cmd,args)=>{
    if(cmd==='save_workspace'||cmd==='cancel_reply')return;
    if(cmd!=='generate_reply')throw Error(cmd);
    const payload=JSON.parse((args as {messages:{content:string}[]}).messages.at(-1)!.content);
    targets.push(payload.targetLines);
    if(targets.length===2)return JSON.stringify({scene:{place:'门口'},beats:[['向导','一'],['向导','二'],['向导','三']]});
    if(targets.length===3)assert.match(payload.rewrite,/选择/);
    return JSON.stringify(script());
  });
  try{
    await vm.performStage('','','','linear','quickStart');
    const head=vm.selected.value!.stageRoute!.anchor;
    await assert.rejects(vm.performStage('','',head,'linear','quickStart'),/正在播放/);
    await vm.performStage('','',head,'linear','prefetch');
    await new Promise(r=>setTimeout(r,0));
    assert.deepEqual(targets,[[6,10],[30,40],[15,20]]);
    assert.match(vm.stageBufferInfo(vm.selected.value!.stageRoute!.batch!)!.label,/就绪/);
    assert.equal(vm.selected.value!.messages.length,1);
  }finally{clearMocks();}
});
