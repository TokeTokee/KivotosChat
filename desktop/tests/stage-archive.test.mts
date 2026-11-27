import {test} from 'node:test';
import assert from 'node:assert/strict';
import {archiveTurns,archiveMatch,filterArchive,stageScript} from '../src/stageArchive.ts';
import type {Message} from '../src/model.ts';
import type {StageFrame} from '../src/storyStage.ts';

test('archive keeps scene visits and only actually delivered player choices in order',()=>{
  const frame:StageFrame={v:1,place:'咖啡厅',backdrop:'cafe',speaker:'向导',onStage:['向导','来宾'],mood:'calm',narration:'推开门。',line:'欢迎。',choices:['没选的台词','所选台词']};
  const first:Message={id:'one',at:1,mode:'story',mine:false,text:'欢迎。',stage:frame};
  const user:Message={id:'reply',at:2,mode:'story',mine:true,text:'所选台词'};
  const all=archiveTurns([first,user,{...first,id:'two',replyTo:'reply',favorite:true,stage:{...frame,place:'图书馆'}},
    {...first,id:'three'},{...first,id:'x',revoked:true},{...first,id:'y',mode:'dialogue'},
    {...first,id:'z',failed:true},{...user,id:'private',text:'幕后建议'}]);
  assert.deepEqual(all.map(x=>x.scene),[1,2,3]);
  assert.equal(filterArchive(all,'来宾',false).length,3);
  assert.deepEqual(filterArchive(all,'咖啡厅',false).map(t=>t.id),['one','three']);
  assert.equal(archiveMatch(all[0]!,'推开')?.source,'旁白');
  assert.equal(archiveMatch(all[1]!,'所选台词')?.source,'我');
  assert.equal(archiveMatch(all[0]!,'没选'),undefined);
  assert.equal(archiveMatch(all[0]!,'来宾')?.source,'在场');
  assert.equal(archiveMatch({...all[0]!,frame:{...frame,line:'A[1]',onStage:[]}},'[1]')?.excerpt,'A[1]');
  assert.equal(archiveMatch({...all[0]!,frame:{...frame,onStage:[]}},'向导')?.source,'发言人');
  const match=filterArchive(all,'所选台词',true);
  assert.deepEqual(match.map(t=>t.id),['two']);
  const script=stageScript('分支','向导',match);
  assert.match(script,/第 2 场 · 图书馆/);
  assert.ok(script.indexOf('所选台词')<script.indexOf('推开门'));
  assert.ok(!script.includes('没选')&&!script.includes('幕后建议')&&!script.includes('咖啡厅'));
  assert.equal(archiveTurns([{...user,revoked:true},{...first,replyTo:user.id}])[0]!.answer,undefined);
});
