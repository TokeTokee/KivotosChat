import {mockIPC,clearMocks} from '@tauri-apps/api/mocks';
import {useWorkspace} from '../src/useWorkspace.ts';
import assert from 'node:assert/strict';
import {test} from 'node:test';
import {readStage,decodeStage,lastStory,stageBody,stageCast,type StageFrame} from '../src/storyStage.ts';
import {emptyWorkspace,newRole,messagePrompt,readDesktopBackup} from '../src/model.ts';
import {portableImport,portableExport} from '../src/deviceSync.ts';

const frame:StageFrame={v:1,place:'咖啡厅',backdrop:'cafe',speaker:'向导',onStage:['向导'],mood:'bright',narration:'门铃响了。',line:'有空吗？',choices:['先坐吧。','我想去窗边。']};
test('stage enforces two playable choices, registered speaker and strict location',()=>{
  assert.deepEqual(decodeStage(JSON.stringify(frame),['向导'],'咖啡厅'),frame);
  for(const change of [{v:2},{choices:['嗯','嗯']},{choices:['一','二','三']},{speaker:'缺席'},{line:''},{place:'车站'},{onStage:[]},{onStage:['向导','来宾']},{onStage:['向导','向导']},{onStage:['别人']}])
    assert.throws(()=>decodeStage(JSON.stringify({...frame,...change}),['向导'],'咖啡厅'));
});
test('stage options survive exchange and backup while narrative prompts only see spoken words',()=>{
  const w=emptyWorkspace(),room=newRole('base','向导');
  room.messages.push({id:'reply01',mode:'story',mine:false,text:stageBody(frame),at:3,stage:frame});
  w.conversations.push(room);
  const copy=emptyWorkspace();portableImport(copy,portableExport(w));
  const rec=lastStory(copy.conversations[0].messages);
  assert.deepEqual(rec?.stage,frame);
  assert.deepEqual(lastStory(readDesktopBackup(JSON.parse(JSON.stringify(copy))).conversations[0].messages)?.stage,frame);
  const prompt=JSON.stringify(messagePrompt(copy,copy.conversations[0],'story'));
  assert.ok(prompt.includes(frame.line)&&frame.choices.every(c=>!prompt.includes(c)));
  room.messages[0].revoked=true;
  const revoked=emptyWorkspace();portableImport(revoked,portableExport(w));
  assert.equal(revoked.conversations[0].messages[0].stage,undefined);
  assert.equal(readStage({}),undefined);
});
test('worldline filters the cast, confirmed participants take precedence over director wishes',()=>{
  const w=emptyWorkspace();const focus=newRole('branch','向导'),guest=newRole('branch','优香'),foreign=newRole('base','异线角色');
  w.worlds.push({id:'branch',name:'分支',parent:'base',created:1,about:'',strict:true,scene:{revision:3,place:'咖啡厅',time:'',cast:[focus.id],facts:'',from:'',updated:1}});
  w.conversations.push(focus,guest,foreign);
  assert.deepEqual(stageCast(w,focus,guest.name).map(r=>r.id),[focus.id]);
  w.worlds[1].strict=false;
  assert.deepEqual(stageCast(w,focus,guest.name).map(r=>r.id),[focus.id,guest.id]);
});
test('interactive choices, custom input, private direction and a rejected reply use the real conversation workflow',async()=>{
  Object.defineProperty(globalThis,'window',{configurable:true,value:{}});
  const work=emptyWorkspace(),room=newRole('base','向导');
  work.defaultProvider='test';work.providers=[{id:'test',base:'http://localhost',model:'fixture',name:'fixture',hasKey:true}];
  room.messages.push({id:'arrival',mine:false,at:1,mode:'dialogue',text:'我快到咖啡厅了'});
  work.conversations.push(room);work.mode='story';work.selectedConversation=room.id;
  work.reviewSettings={facts:false,mode:false};
  const vm=useWorkspace();vm.data.value=work;vm.ready.value=true;
  let raw=JSON.stringify(frame),saves=0;
  const inputs:{teacherLine:string;directorNote:string}[]=[];
  mockIPC((command,args)=>{
    if(command==='save_workspace'){saves++;return;}
    if(command==='generate_reply'){
      const rows=(args as {messages:{content:string}[]}).messages;
      assert.ok(rows.some(r=>r.content.includes('我快到咖啡厅了')));
      inputs.push(JSON.parse(rows[rows.length-1].content));return raw;
    }
    throw Error(command);
  });
  try{
    await vm.performStage('','让客人稍后到', '');
    const current=vm.selected.value!;
    const first=lastStory(current.messages)!;
    assert.deepEqual(first.stage,frame);
    await vm.performStage(frame.choices[0],'',first.id);
    await vm.performStage('还有个新想法','',lastStory(current.messages)!.id);
    assert.deepEqual(current.messages.filter(m=>m.mine).map(m=>m.text),[frame.choices[0],'还有个新想法']);
    assert.deepEqual(inputs.map(i=>[i.teacherLine,i.directorNote]),[['','让客人稍后到'],[frame.choices[0],''],['还有个新想法','']]);
    assert.ok(!current.messages.some(m=>m.text.includes('让客人稍后到')));
    await assert.rejects(vm.performStage('过期','',first.id));
    raw='{}';const count=current.messages.length;
    await assert.rejects(vm.performStage('保留用户草稿','',lastStory(current.messages)!.id));
    assert.equal(current.messages.length,count);assert.equal(saves,3);
  }finally{clearMocks();}
});


test('step repair preserves the turn and accepts one fenced frame with literal backticks',async()=>{
  Object.defineProperty(globalThis,'window',{configurable:true,value:{}});
  const work=emptyWorkspace(),room=newRole('base','向导');
  work.defaultProvider='test';work.providers=[{id:'test',base:'http://localhost',model:'fixture',name:'fixture',hasKey:true}];
  work.conversations.push(room);work.mode='story';work.selectedConversation=room.id;
  work.reviewSettings={facts:false,mode:false};
  const vm=useWorkspace();vm.data.value=work;vm.ready.value=true;
  const body={...frame,line:'我读到 ``` 三个符号。'};
  const marked='正文\r\n```JSON\r\n'+JSON.stringify(body)+'\r\n```\r\n结束';
  for(const bad of [marked+'\n{}',marked+'\n'+marked,marked.replace('```JSON','```js')])
    assert.throws(()=>decodeStage(bad,['向导']));
  let count=0,offline=false;
  mockIPC((cmd,args)=>{
    if(cmd==='save_workspace')return;
    if(cmd!=='generate_reply')throw Error(cmd);
    count++;
    const request=args as {stageFrame:boolean;messages:{content:string}[]};
    const turn=JSON.parse(request.messages.at(-1)!.content);
    assert.equal(request.stageFrame,true);
    if(offline)throw Error('网络中断');
    assert.equal(turn.teacherLine,'到了。');assert.equal(turn.directorNote,'门口见');
    if(count===1)return '{"choices":[]}';
    assert.match(turn.rewrite,/choices/);
    return marked;
  });
  try{
    await vm.performStage('到了。','门口见','');
    const current=vm.selected.value!;
    assert.equal(count,2);
    assert.deepEqual(current.messages.map(m=>m.text),['到了。',stageBody(body)]);
    offline=true;
    await assert.rejects(vm.performStage('重试','',''+lastStory(current.messages)!.id),/网络中断/);
    assert.equal(count,3);assert.equal(current.messages.length,2);
  }finally{clearMocks();}
});
