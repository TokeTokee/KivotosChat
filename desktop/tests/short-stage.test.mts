import assert from 'node:assert/strict';
import {test} from 'node:test';
import {mockIPC,clearMocks} from '@tauri-apps/api/mocks';
import {emptyWorkspace,newRole,readDesktopBackup} from '../src/model.ts';
import {portableExport,portableImport} from '../src/deviceSync.ts';
import {useWorkspace} from '../src/useWorkspace.ts';
import {readShortStage,shortStageModel,repairShortOptions,checkShortContinuation,shortContinuation} from '../src/shortStage.ts';
import {stageReport,unpackStageResponse} from '../src/stageReport.ts';
import {queuedBeats,readRoute,routeWire,type StageAction} from '../src/linearStage.ts';

const script=(batch:number)=>'地点：图书馆\n旁白：书页翻动。\n'+Array.from({length:8},(_,i)=>'@1：第'+batch+'段第'+(i+1)+'句。').join('\n')+'\n选项：先看这里。｜好的。\n选项：看窗边。｜跟我来。';
test('line protocol preserves narration, strict participants and usable text without choices',()=>{
  const raw='地点：图书馆\n旁白：雨停了。\n@1：进来吧。\n优香:书还在。\n@1：我来找。\n@1：\n选项一：缺少对应回应';
  const beats=readShortStage(raw,['向导','优香'],'图书馆');
  assert.deepEqual(beats.map(b=>b.frame.speaker),['向导','优香','向导']);
  assert.equal(beats[0]!.frame.narration,'雨停了。');assert.deepEqual(beats[2]!.frame.onStage,['向导','优香']);
  assert.ok(beats.every(b=>!b.reactions.length&&!b.frame.choices.length));
  assert.throws(()=>readShortStage(raw.replace('@1：','老师：'),['向导','优香']),/未识别/);
  assert.throws(()=>readShortStage(raw,['向导','优香'],'车站'),/严格世界线/);
  assert.equal(shortStageModel('','deepseek-v4-flash'),'deepseek-v4-flash');
  assert.equal(shortStageModel('','deepseek-v4-pro'),'');
});
test('short Flash chapters prefetch, play locally, rewrite, and round-trip through backup and sync',async()=>{
  Object.defineProperty(globalThis,'window',{configurable:true,value:{}});
  const work=emptyWorkspace(),role=newRole('base','向导');
  role.stageStyle='short';work.defaultProvider='local';work.mode='story';work.selectedConversation=role.id;
  work.conversations.push(role);work.providers=[{id:'local',base:'http://localhost',model:'long',name:'fixture',intentModel:'fast',hasKey:true}];
  work.reviewSettings={facts:false,mode:false};
  const vm=useWorkspace();vm.data.value=work;vm.ready.value=true;
  const calls:any[]=[];
  mockIPC((cmd,args)=>{
    if(cmd==='save_workspace'||cmd==='cancel_reply')return;
    if(cmd!=='generate_reply')throw Error(cmd);
    const req=args as {model:string;shortStage:boolean;stageLines?:number;messages:{content:string}[]};
    assert.equal(req.model,'fast');assert.equal(req.shortStage,true);assert.equal(req.stageLines,undefined);
    calls.push(JSON.parse(req.messages.at(-1)!.content));
    if(calls.length===1)return '@9：错位。\n';
    return {text:script(calls.length),usage:{input:100,output:35,cached:0}};
  });
  const room=()=>vm.selected.value!;
  const play=(action:StageAction,speech='')=>vm.performStage(speech,'',room().stageRoute?.anchor??'','short',action);
  try{
    await play('next');assert.equal(room().messages.length,1);assert.match(calls[1].rewrite,/编号/);
    await play('prefetch');assert.deepEqual(calls.map(c=>c.targetLines),[[8,10],[5,7],[8,10]]);
    await new Promise(resolve=>setTimeout(resolve,0));
    assert.equal(vm.stageSamples.value.length,3);
    assert.equal(vm.stageSamples.value[0]!.usage?.output,35);
    assert.ok(vm.stageSamples.value.some(r=>r.result.startsWith('剧本格式未通过 · ')));
    assert.equal(calls[2].handoff.lastWords,'第2段第8句。');
    assert.equal(calls[2].upcoming.at(-1)[3],'第2段第8句。');
    for(let i=0;i<6;i++)await play('next');
    await play('choice','看窗边。');assert.equal(room().messages.at(-1)?.stage?.line,'跟我来。');
    await play('next');assert.equal(room().messages.at(-1)?.stage?.line,'第3段第1句。');assert.equal(calls.length,3);
    await play('prefetch');
    await new Promise(resolve=>setTimeout(resolve,0));
    assert.ok(vm.stageBufferInfo(room().stageRoute!.batch!)?.ready);
    assert.match(vm.stageBufferInfo(room().stageRoute!.batch!)?.timing??'',/备稿用时/);
    for(let i=0;i<6;i++)await play('next');
    await play('choice','先看这里。');await play('next');
    assert.equal(room().messages.at(-1)?.stage?.line,'第4段第1句。');assert.equal(calls.length,4);
    await vm.performStage('出发。','请留在图书馆。',room().stageRoute!.anchor,'short','write',['向导']);assert.equal(calls.length,5);assert.equal(calls[4].teacherLine,'出发。');
    await play('prefetch');assert.equal(calls[5].directorNote,'请留在图书馆。');assert.deepEqual(calls[4].openingCast,['向导']);
    const copy=emptyWorkspace();portableImport(copy,portableExport(vm.data.value));
    for(const data of [copy,readDesktopBackup(JSON.parse(JSON.stringify(vm.data.value)))]){
      assert.equal(data.conversations[0]?.stageStyle,'short');assert.equal(data.conversations[0]?.stageRoute?.short,true);
      assert.equal(data.conversations[0]?.stageRoute?.remaining.length,7);assert.equal(data.conversations[0]?.stageRoute?.direction,'请留在图书馆。');
    }
  }finally{clearMocks();}
});

test('a repeated stretch of the prior script is rejected and incomplete choices can be filled independently',()=>{
  const raw='@1：出门左转，直走两百米。\n@2：「「左转两百米，我记住了！」」\n@1：下车以后再给我回信。';
  const beats=readShortStage(raw,['普拉娜','阿罗娜']);
  assert.equal(beats[1]!.frame.line,'左转两百米，我记住了！');
  assert.throws(()=>checkShortContinuation(beats,beats.slice(0,2).map(b=>b.frame)),/重复/);
  checkShortContinuation(beats,[beats[0]!.frame]);
  const repaired=repairShortOptions(beats,'选项A：「一起等车。」｜「在这里等。」\n选项B：先去买票。 → 我带路。');
  assert.deepEqual(repaired[1]?.frame.choices,['一起等车。','先去买票。']);
  assert.deepEqual(repaired[1]?.reactions,['在这里等。','我带路。']);
  assert.equal(repaired[0]?.frame.line,beats[0]?.frame.line);
});

test('short stage resolves unique role names and directs arrivals, exits and expressions',()=>{
  const names=['天童爱丽丝','早濑优香','阿罗娜（Arona）','另一个优香'];
  const raw=['地点：图书馆','在场：＠１、@2、Arona','**＠１（沉思）：**书上少了一页。',
    '退场：早濑优香、Arona','【爱丽丝】我认得这个印章。','@1（天童爱丽丝）：看窗边。',
    '入场：@3','【Arona】我找到借条了。','离场：@1'].join('\n');
  const beats=readShortStage(raw,names);
  assert.equal(beats[0]?.frame.mood,'thoughtful');
  assert.deepEqual(beats.map(b=>b.frame.speaker),[names[0],names[0],names[0],names[2]]);
  assert.deepEqual(beats.map(b=>b.frame.onStage),[names.slice(0,3),[names[0]],[names[0]],[names[2]]]);
  assert.throws(()=>readShortStage(raw.replace('早濑优香、Arona','优香、Arona'),names),/不明确/);
  assert.throws(()=>readShortStage(raw.replace('、@2、Arona','、@2（爱丽丝）、Arona'),names),/不明确/);
  assert.throws(()=>readShortStage(raw.replace('入场：@3',''),names),/不在场/);
  const next='@1：甲\n@1：乙\n@1：丙';
  assert.throws(()=>readShortStage(next,names,undefined,beats.at(-1)!.frame),/不在场/);
  assert.deepEqual(readShortStage(next,names,undefined,beats.at(-1)!.frame,undefined,true)[0]?.frame.onStage,[names[0]]);
  const edited=readShortStage('意外访客：不能分给名单里的任何人。\n'+raw,names);
  assert.deepEqual(edited.map(b=>b.frame),beats.map(b=>b.frame));
  assert.throws(()=>readShortStage(raw,names,undefined,undefined,[names[0]!]),/指定/);
});

test('choices stay at the dramatic turn across aliases and overlapping batch boundaries',()=>{
  const names=['阿罗娜（Arona / Aro）'];
  const raw=['@01：前台已经打烊。','Aro：我们要走哪条路？','选项A：绕远。｜我来带路。','选项B：直走。｜跟着路灯。',
    '@1/Arona：好。','@01：街上亮起了灯。','Aro：电车正在进站。'].join('\n');
  const beats=readShortStage(raw,names);
  assert.deepEqual(beats[1]!.frame.choices,['绕远。','直走。']);
  assert.deepEqual(beats[1]!.reactions,['我来带路。','跟着路灯。']);
  assert.equal(beats.filter(b=>b.reactions.length).length,1);
  assert.ok(readShortStage(raw.replace('直走。｜跟着路灯。','绕远！｜我来带路！'),names).every(b=>!b.reactions.length));
  assert.deepEqual(shortContinuation(beats,[beats[0]!.frame],true),beats.slice(1));
  assert.deepEqual(shortContinuation(beats,[beats[0]!.frame],false),beats);
});

test('split choices remember the actual responder through wire restore even when the stage roster is reversed',()=>{
  const beats=readShortStage('在场：@2、@1\n@1：图册夹着便签。\n普拉娜从抽屉里拿出了一份登记册。\n@2：老师，你想从哪里查起？\n选项A：老师：查登记。\n回应A：@1：我去翻找。\n选项B：看纸条。\n回应B：@2：我来核对。\n@1：一起找找。\n@2：找到页码了。',['阿罗娜','普拉娜']);
  const pick=beats[1]!;
  assert.deepEqual(pick.frame.choices,['查登记。','看纸条。']);
  assert.match(pick.frame.narration,/登记册/);
  const full={anchor:'save',total:4,short:true,reactions:[],remaining:beats.slice(1)};
  const loaded=readRoute(routeWire(full))!;
  assert.deepEqual(loaded.remaining[0]!.reactionSpeakers,['阿罗娜','普拉娜']);
  const route=readRoute(routeWire({...loaded,reactions:pick.reactions,reactionSpeakers:pick.reactionSpeakers,remaining:beats.slice(2)}));
  for(const [i,speaker] of ['阿罗娜','普拉娜'].entries()){
    const played=queuedBeats(route,'save',pick.frame,'choice',pick.frame.choices[i]!)![0]!.frame;
    assert.equal(played.speaker,speaker);assert.equal(played.line,pick.reactions[i]);assert.ok(!played.line.includes('@'));
  }
  const raw='在场：@1\n@1：甲。\n@1：乙。\n@1：丙。\n选项A：一。\n回应B：甲。\n选项B：二。｜@2：乙。';
  assert.ok(readShortStage(raw,['阿罗娜','普拉娜']).every(b=>!b.reactions.length));
});
test('echoes interleaved with new dialogue preserve new stage directions and real cast changes',()=>{
  const beats=readShortStage('在场：@1、@2\n@1：先把借阅登记簿找出来。\n@2：我们需要打开柜门。\n@1：纸条后面还有一行字。\n@2：钥匙藏在旧信封里。\n@1：先用铅笔把纸压平。',['甲','乙']);
  const a=beats[0]!,b=beats[2]!,past=[a.frame,b.frame];
  const next=shortContinuation([{...a,frame:{...a.frame,narration:'甲把椅子拉近。'}},beats[1]!,b,beats[3]!,beats[4]!],past,true);
  assert.deepEqual(next.map(b=>b.frame.line),[beats[1]!,beats[3]!,beats[4]!].map(b=>b.frame.line));
  assert.equal(next[0]!.frame.narration,'甲把椅子拉近。');
  assert.equal(shortContinuation(beats,past.map(f=>({...f,onStage:['甲']})),true).length,5);
  const protectedPick={...a,frame:{...a.frame,choices:['甲','乙']},reactions:['答一','答二']};
  assert.equal(shortContinuation([protectedPick,...beats.slice(1)],past,true).length,5);
});
test('stage usage weights cached input and distinguishes missing counts from zero',()=>{
  const sample={world:'w',owner:'c',model:'flash',action:'备稿',elapsed:100,result:'成功'};
  const report=stageReport([{}, {input:100,cached:0},{input:900,cached:810}].map(usage=>({...sample,usage})));
  assert.match(report,/81.0%（有数据 2\/3）/);assert.match(report,/缓存命中 —/);assert.match(report,/缓存命中 0/);
  assert.deepEqual(unpackStageResponse('old'),{text:'old'});
  const truncated=unpackStageResponse({error:'STAGE_OUTPUT_LENGTH',usage:{input:100,output:10,cached:101}});
  assert.equal(truncated.error,'STAGE_OUTPUT_LENGTH');assert.equal(truncated.usage?.output,10);assert.equal(truncated.usage?.cached,undefined);
});

test('numbered roster separated by spaces and joined number/name headers retain the matched speaker',()=>{
  const names=['阿罗娜','普拉娜'];
  const lines='在场：@1 @2\n@1阿罗娜：老师，您来了。\n@2普拉娜：文件已经收到。\n@1：现在就看。';
  assert.deepEqual(readShortStage(lines,names).map(b=>b.frame.speaker),[names[0],names[1],names[0]]);
  assert.throws(()=>readShortStage(lines.replace('@2普拉娜','@2阿罗娜'),names));
});
