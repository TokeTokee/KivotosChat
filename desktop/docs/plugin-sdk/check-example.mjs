import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import {runInNewContext} from 'node:vm';
const read=async p=>JSON.parse(await readFile(new URL(p,import.meta.url),'utf8'));
const m=await read('example.chat-hook.json'),events=await read('events.json');
for(const [phase,expected] of [['beforeRequest','expectedRequestPatch'],['afterResponse','expectedResponsePatch']]){
  const result=runInNewContext("(function(event){'use strict';\n"+m.hooks[phase]+"\n})(event)",{event:structuredClone(events[phase])},{timeout:350});
  assert.deepEqual(JSON.parse(JSON.stringify(result)),events[expected]);
}
console.log('Both example hooks passed.');

const structured=await read('example.structured.json');
const run=(phase,event)=>runInNewContext("(function(event){'use strict';\n"+structured.hooks[phase]+"\n})(event)",{event},{timeout:350});
const patch=run('beforeRequest',{seq:17,lastPatchId:null,body:{messages:[{role:'user',content:'/结构示例'}]}});
assert.equal(patch.tool_choice.function.name,patch.tools[0].function.name);
assert.equal(patch.patchId,'17');
const call={id:'example',type:'function',function:{name:'submit_dialogue',arguments:JSON.stringify({message:'你好'})}};
const result=run('afterResponse',{seq:17,reasoning:'',text:call.function.arguments,toolCalls:[call]});
assert.equal(JSON.parse(result.text).message,'你好');
console.log('Structured plugin example passed.');
