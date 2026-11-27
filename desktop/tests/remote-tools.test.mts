import test from 'node:test';
import assert from 'node:assert/strict';
import { newDelivery, deliveryRequest, advanceDelivery, digestText, nativeFile } from '../src/hermesDelivery.ts';
import { newQqRoute, qqSavedOptions } from '../src/remoteTools.ts';
import {chartSource} from '../src/officeXml.ts';
import {calculateFormula} from '../src/officeFormula.ts';
import {studyRepository,studyMessages,makeStudySession,type StudyHistory,type StudyTurn} from '../src/studyHistory.ts';
import type { Role } from '../src/model.ts';

test('research survives reopening, uses the original quotes, and concurrent writes stay in their original world and session',async()=>{
  const files=new Map<string,StudyHistory>();
  const store={get:async(world:string)=>structuredClone(files.get(world)??null),set:async(h:StudyHistory)=>{files.set(h.world,structuredClone(h));}};
  const repo=studyRepository(store), first=makeStudySession(), other=makeStudySession();
  const quote={name:'来源.txt',digest:'source-hash',offset:20,text:'原文摘录'};
  const turn:StudyTurn={id:'turn1',at:1,question:'原文说了什么？',quotes:[quote],stage:'pending',answer:''};
  await repo.edit('world1',h=>{first.turns=[turn];h.sessions.push(first);h.active=first.id;});
  await Promise.all([repo.edit('world1',h=>{h.sessions.push(other);h.active=other.id;}),repo.edit('world1',h=>{
    const t=h.sessions.find(s=>s.id===first.id)!.turns[0]!;t.stage='complete';t.answer='见原文 [S1]。';
  }),repo.edit('world2',h=>{h.sessions.push(makeStudySession());})]);
  const reopened=studyRepository(store);
  const h=await reopened.edit('world1',h=>{h.active=first.id;h.sessions[0]!.turns.push({...turn,id:'turn2',question:'为什么？'});});
  const messages=studyMessages(h,'world1',first.id,'turn2');
  assert.match(messages[1]!.content,/原文摘录/);assert.match(messages[2]!.content,/见原文/);
  assert.equal(h.sessions.length,2);assert.equal((await reopened.load('world2')).sessions[0]!.turns.length,0);
  assert.throws(()=>studyMessages(h,'world2',first.id,'turn2'));
});

test('local chart ranges and Excel formula recalculation use the original sheet and respect lazy IF',()=>{
  assert.deepEqual(chartSource("'Q1''s'!$B$2:$B$4",3),{sheet:"Q1's",address:'B4'});
  assert.throws(()=>chartSource("'[missing.xlsx]Sheet'!A1",1));
  assert.throws(()=>chartSource("A!A1:B2",2));
  const values=[12,9,0];
  const fetch=(ref:{row:number;sheet:string})=>ref.sheet==='记录'?values[ref.row-1]??null:null;
  assert.equal(calculateFormula("IF('记录'!A1>0,SUM('记录'!A1:A3)*2,1/0)",'计算',fetch),42);
  assert.equal(calculateFormula('ROUND(-1.55,1)+MOD(-4,3)','数据',fetch),0.4);
  assert.throws(()=>calculateFormula('UNKNOWN(1)','数据',fetch));
});

test('native delivery keeps step IDs across a retry, binds read evidence and verifies the exact final bytes',async()=>{
  let run=await newDelivery('https://test.invalid','整理记录',{name:'记录.txt',text:'一行\n另一行'});
  assert.deepEqual(deliveryRequest(run),deliveryRequest(structuredClone(run)));
  const doc={name:'记录.txt',sha256:run.digest,lineCount:2};
  const evidence=JSON.stringify({schema:'kivotos-hermes-native-result-v1',documents:[doc]});
  const mismatch=JSON.stringify({schema:'kivotos-hermes-native-result-v1',documents:[{...doc,name:'其他.txt'}]});
  await assert.rejects(advanceDelivery(run,mismatch));
  run=await advanceDelivery(run,evidence);
  const model=deliveryRequest(run) as {messages:{content:string}[]};
  assert.deepEqual(JSON.parse(model.messages[1]!.content).readEvidence,doc);
  run=await advanceDelivery(run,JSON.stringify({tool:'search',text:'一行'}));
  assert.equal(deliveryRequest(run).readId,run.ids[0]);
  run=await advanceDelivery(run,evidence);
  await assert.rejects(advanceDelivery(run,JSON.stringify({tool:'search',text:'再查'})));
  run=await advanceDelivery(run,JSON.stringify({tool:'markdown',text:'# 中文结果'}));
  const req=deliveryRequest(run).request as {readId:string;decisionId:string;text:string;name:string};
  assert.equal(req.readId,run.ids[2]);assert.equal(req.decisionId,run.ids[3]);
  const receipt={schema:'kivotos-hermes-delivery-v1',name:req.name,text:req.text,size:Buffer.byteLength(req.text),sha256:await digestText(req.text)};
  await assert.rejects(advanceDelivery(run,JSON.stringify({...receipt,size:req.text.length})));
  assert.equal((await advanceDelivery(run,JSON.stringify(receipt))).state,'complete');
});
test('native source and QQ route limits are enforced before uploading',async()=>{
  assert.equal(nativeFile('研究报告.pdf','内容').name,'研究报告 pdf.txt');
  assert.throws(()=>nativeFile('空.txt',''));
  assert.throws(()=>nativeFile('大.txt','a'.repeat(12001)));
  const role={id:crypto.randomUUID(),name:'爱丽丝',persona:'角色设定'} as Role;
  const route=await newQqRoute(role,'group','123456','234567,234567,345678',10);
  assert.equal(route.roleId,role.id);assert.deepEqual(route.allowedUsers,['234567','345678']);
  assert.equal(route.includeReferences,false);
  await assert.rejects(newQqRoute(role,'group','123456','',1));
});
test('editing a QQ binding preserves its existing policies and drops service-only fields',()=>{
  const proactive={enabled:true,min:25,groupConsent:true};
  const memory={enabled:true,autoUse:true};
  const saved={proactive,memory,stickerVisualCollect:true,pythonRepair:false,replyBackend:'hermes'};
  assert.deepEqual(qqSavedOptions({...saved,id:'other',roleId:'foreign',revision:7,selfId:'sender',
    memoryStatus:{active:3},last:{state:'sent'},attemptsToday:6,profile:{}}),saved);
});
