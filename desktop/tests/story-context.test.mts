import {test} from 'node:test';
import assert from 'node:assert/strict';
import {archiveTurns,playedScenes,playedSceneText} from '../src/stageArchive.ts';
import {promptUsage} from '../src/promptUsage.ts';
import {readStagePrefs,narrativePreset} from '../src/stageReading.ts';
import type {Message} from '../src/model.ts';

test('recap retains three delivered visits, the last choice and only remaining cast',()=>{
  function row(id:string,place:string):Message{return {id,at:1,mine:false,mode:'story',text:'早安',stage:{v:1,place,backdrop:'cafe',speaker:'向导',mood:'calm',line:'早安',narration:'',choices:['未选内容','另一个选项'],onStage:['向导','来宾']}};}
  const final=row('5','丁');
  final.stage={...final.stage!,line:'😀'.repeat(90),onStage:['向导']};
  const rows=archiveTurns([row('1','甲'),row('2','乙'),row('3','丙'),{id:'reply',text:'备好车票',at:1,mine:true,mode:'story'},
    {...row('4','丁'),replyTo:'reply'},final,{...row('6','隐藏'),revoked:true}]);
  const scenes=playedScenes(rows);
  assert.deepEqual(scenes.map(s=>s.place),['乙','丙','丁']);
  assert.deepEqual(scenes[2]?.cast,['向导']);
  assert.equal(scenes[2]?.answer,'备好车票');
  assert.equal(scenes[2]?.line,'😀'.repeat(79)+'…');
  assert.doesNotMatch(playedSceneText(scenes[2]!),/未选内容/);
});
test('prompt usage counts Unicode scalars and older reading preferences remain neutral',()=>{
  assert.deepEqual(promptUsage([{role:'system',content:'abcd'},{role:'user',content:'老师😀'},{role:'user',content:'a'}]),
    {messages:3,characters:8,estimatedTokens:5,byRole:{system:4,user:4}});
  assert.equal(narrativePreset(readStagePrefs({narrative:'unknown'}).narrative).guide,'');
  assert.equal(readStagePrefs({narrative:'mystery'}).narrative,'mystery');
});
