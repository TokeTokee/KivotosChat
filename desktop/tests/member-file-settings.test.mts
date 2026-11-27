import test from 'node:test';
import assert from 'node:assert/strict';
import {activeMention,memberPage} from '../src/memberPicker.ts';
import {emptyWorkspace,newRole} from '../src/model.ts';
import {portableExport,portableImport} from '../src/deviceSync.ts';
import {defaultScope,permits} from '../src/syncScope.ts';

test('mentions follow the caret, including a CJK prefix, without capturing email or a selection',()=>{
  assert.deepEqual(activeMention('请@优 后半句',3),{start:1,end:3,query:'优'});
  assert.deepEqual(activeMention('问 @',3),{start:2,end:3,query:''});
  for(const text of ['me@example','@@a','@候选 ','@候选，'])assert.equal(activeMention(text,text.length),undefined);
  assert.equal(activeMention('问 @',3,2),undefined);
});
test('member search starts from the complete roster and clamps the current page',()=>{
  const rows=Array.from({length:24},(_,i)=>({name:'角色'+i}));
  assert.equal(memberPage(rows,'',2).items[0].name,'角色16');
  assert.deepEqual(memberPage(rows,'21',2).items,[rows[21]]);
  assert.equal(memberPage(rows,'无',0).total,0);
});
test('default, explicit backend and cleared override survive exchange without exporting credentials',()=>{
  const source=emptyWorkspace(),target=emptyWorkspace();
  const a=newRole('base','甲'),b=newRole('base','乙');
  a.fileBackend='hermes';b.fileBackend=null;a.fileAssistantEnabled=true;a.desktopTaskRecognition=false;
  source.defaultFileBackend='openclaw';source.conversations.push(a,b);
  portableImport(target,portableExport(source));
  assert.equal(target.defaultFileBackend,'openclaw');
  assert.equal(target.conversations.find(r=>r.id===a.id)?.fileBackend,'hermes');
  assert.equal(target.conversations.find(r=>r.id===a.id)?.desktopTaskRecognition,false);
  assert.equal(target.conversations.find(r=>r.id===b.id)?.fileBackend,null);
  const plan=defaultScope();plan.phone={roles:[a.id],groups:['profile']};
  assert.ok(permits(plan,'phone','filepref/global/default',null));
  assert.ok(permits(plan,'phone','filepref/room/'+a.id,null));
  assert.ok(!permits(plan,'phone','filepref/room/'+b.id,null));
  plan.phone.groups=['dialogue'];assert.ok(!permits(plan,'phone','filepref/global/default',null));
});
