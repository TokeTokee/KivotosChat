import assert from 'node:assert/strict';
import {test} from 'node:test';
import {mockIPC,clearMocks} from '@tauri-apps/api/mocks';
import {emptyWorkspace,newRole,messagePrompt,type Message} from '../src/model.ts';
import {useWorkspace} from '../src/useWorkspace.ts';
import {phoneHandoff,stalePhoneRoute} from '../src/phoneHandoff.ts';
import {readShortStage} from '../src/shortStage.ts';
import {readRoute,routeWire,type StageRoute} from '../src/linearStage.ts';
import {knownStageFacts} from '../src/storyStage.ts';
import {stageSuggestion,applySuggestion} from '../src/conversationReview.ts';

const phone=(id:string,text:string,at:number,mine=true):Message=>({id,text,at,mine,mode:'dialogue'});
test('story carries the latest change, its reply and a bookmark with a bounded and chronological phone history',()=>{
  const work=emptyWorkspace(),role=newRole('base','向导');
  work.conversations.push(role);
  const notes:Message[]=[{...phone('a','蓝色书签',1),favorite:true},phone('b','换到书店',2),
    {...phone('c','行，我带钥匙',3,false),replyTo:'b'},phone('d','改到展馆西门',4),phone('e','我坐末班车过去',5,false),
    ...Array.from({length:9},(_,i)=>phone('m'+(i+6),'晚安'+i,i+6)),
    {...phone('task','取消晚会',18,false),syncDetails:{taskPending:true}},
    {...phone('gone','换到北门',19),revoked:true}];
  role.messages=[...notes].reverse();
  const facts=phoneHandoff(role,true);
  assert.deepEqual(facts.rows.map(m=>m.id),['a','b','c','d','e','m11','m12','m13','m14']);
  const route:StageRoute={anchor:'head',total:3,remaining:[],reactions:[],phoneStamp:facts.stamp};
  assert.equal(stalePhoneRoute(route,facts,0),false);
  notes[3]!.text='改到展馆南门';
  assert.equal(stalePhoneRoute(route,phoneHandoff(role,true),100),true);
  const old={...route,phoneStamp:undefined};
  assert.equal(stalePhoneRoute(old,facts,14),false);assert.equal(stalePhoneRoute(old,facts,5),true);
  for(const stage of [true,false]){
    work.carryStoryContext=true;
    const wire=()=>messagePrompt(work,role,'story',undefined,false,[],stage).map(m=>m.content).join('\n');
    assert.ok(wire().includes(notes[3]!.text));assert.ok(wire().includes('我坐末班车过去'));
    assert.ok(!wire().includes('换到北门'));assert.ok(!wire().includes('取消晚会'));
    work.carryStoryContext=false;assert.ok(!wire().includes(notes[3]!.text));
  }
});

test('confirmed promise retains the listener who then exits, separates later disclosure, and verifies play evidence',()=>{
  const work=emptyWorkspace(),guide=newRole('base','向导'),guest=newRole('base','客人'),away=newRole('base','外人'),later=newRole('base','收信人');
  work.conversations.push(guide,guest,away,later);
  const script=['在场：@1、@2','@1：我把票拿出来了。','事件摘录：经过｜对不上','@2：要几点开门？',
    '@1：我们六点在西门会合。','事件摘录：约定｜六点在西门会合','退场：@2'].join('\n');
  const beats=readShortStage(script,[guide.name,guest.name]),last=beats.at(-1)!;
  assert.equal(beats[0]!.frame.event,undefined);assert.deepEqual(last.frame.onStage,[guide.name]);
  assert.deepEqual(last.heardBy,[guide.name,guest.name]);
  const route:StageRoute={anchor:'head',batch:'b',short:true,total:3,remaining:[last],reactions:[],phoneStamp:'pabc'};
  const restored=readRoute(routeWire(route))!;
  assert.deepEqual(restored.remaining[0]!.heardBy,last.heardBy);assert.equal(restored.phoneStamp,'pabc');
  const msg:Message={id:'event',text:last.frame.line,at:40,mine:false,mode:'story',stage:last.frame,syncDetails:{speakerId:guide.id}};
  guide.messages.push(msg);
  const item=stageSuggestion(work,guide,msg,[guide.id,guest.id])!;
  assert.ok(item);guide.reviews=[item];
  guest.name='改名的客人';
  assert.equal(knownStageFacts(work.conversations,guest).length,0);
  applySuggestion(work,guide,item);
  assert.equal(knownStageFacts(work.conversations,guest)[0]?.label,'亲历');
  assert.deepEqual(knownStageFacts(work.conversations,away),[]);
  const record=msg.syncDetails!.storyRecord as {informed:string[]};record.informed=[later.id];
  assert.equal(knownStageFacts(work.conversations,later)[0]?.label,'事后获知');
  const sent=messagePrompt(work,guest,'dialogue').map(m=>m.content).join('\n');
  assert.ok(sent.includes('亲历 · 六点在西门会合'));
  assert.deepEqual(knownStageFacts(work.conversations,{...guest,world:'outside'}),[]);
  msg.text='源消息改过。';assert.deepEqual(knownStageFacts(work.conversations,guest),[]);
});

test('changing a phone appointment discards warm and saved drafts and a racing foreground response; played dialogue survives',async()=>{
  Object.defineProperty(globalThis,'window',{configurable:true,value:{}});
  const work=emptyWorkspace(),role=newRole('base','向导');
  role.stageStyle='short';role.messages=[phone('note','原来约在东门',1)];work.mode='story';work.selectedConversation=role.id;
  work.conversations.push(role);work.defaultProvider='fixture';work.providers=[{id:'fixture',base:'http://localhost',model:'normal',intentModel:'fast',name:'fixture',hasKey:true}];
  work.reviewSettings={facts:false,mode:false};
  const vm=useWorkspace();vm.data.value=work;vm.ready.value=true;
  const room=()=>vm.selected.value!;
  const advance=(action:'next'|'prefetch')=>vm.performStage('','',room().stageRoute?.anchor??'','short',action);
  const requests:{content:string}[][]=[];
  const script=(n:number)=>Array.from({length:8},(_,i)=>'@1：第'+n+'段第'+(i+1)+'句。').join('\n')+'\n选项：坐里面。｜我来带路。\n选项：去窗边。｜帮你开窗。';
  let delay=false,release:((raw:string)=>void)|undefined;
  mockIPC((cmd,args)=>{
    if(cmd==='save_workspace'||cmd==='cancel_reply')return;
    assert.equal(cmd,'generate_reply');
    const request=(args as {messages:{content:string}[]}).messages;
    requests.push(request);
    if(delay)return new Promise<string>(resolve=>{release=resolve;});
    return script(requests.length);
  });
  try{
    await advance('next');await advance('prefetch');await new Promise(r=>setTimeout(r,0));
    assert.ok(vm.stageBufferInfo(room().stageRoute!.batch!)?.ready);
    room().messages[0]!.text='改到展馆西门见';
    await advance('next');
    assert.equal(requests.length,3);assert.deepEqual(room().messages.filter(m=>m.stage).map(m=>m.stage!.line),['第1段第1句。','第3段第1句。']);
    const req=requests[2]!;
    assert.ok(req.some(m=>m.content.includes('改到展馆西门见')));
    assert.deepEqual(JSON.parse(req.at(-1)!.content).upcoming,[]);
    assert.ok(!req.some(m=>m.content.includes('第2段第6句')));
    const anchor=room().stageRoute!.anchor;
    room().messages[0]!.text='改在车站等';delay=true;
    const pending=advance('next');await new Promise(r=>setTimeout(r,0));assert.ok(release);
    room().messages[0]!.text='今晚取消见面了';release!(script(4));
    await assert.rejects(pending,/场景已变化/);assert.equal(room().stageRoute?.anchor,anchor);
    delay=false;await advance('next');
    assert.equal(room().messages.at(-1)?.stage?.line,'第5段第1句。');
    assert.ok(requests[4]!.some(m=>m.content.includes('今晚取消见面了')));
  }finally{clearMocks();}
});
