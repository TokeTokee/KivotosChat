import {test} from 'node:test';
import assert from 'node:assert/strict';
import {runRequestChain,type HookSlot} from '../src/requestHookChain.ts';

test('without matching hooks there is no view, mutation or pending promise',()=>{
  const unexpected=()=>{throw Error('unexpected hook work')};
  assert.equal(runRequestChain([],'before',unexpected,unexpected,unexpected,unexpected),undefined);
});
test('receive committed state in registration order and isolate each invalid patch',async()=>{
  const seen:number[]=[],diagnostics:string[]=[];let value=0;
  const slots:HookSlot[]=[0,1,2,3,4].map(index=>({index,phase:'before'}));
  const peer={script:{id:'sample'},slots,notify:(_:string,s:unknown)=>diagnostics.push(String(s)),async call(slot:HookSlot,state:unknown){
    seen.push(Number(state));if(slot.index===2)throw Error('timeout');
    return [1,null,null,-1,3][slot.index];
  }};
  await runRequestChain([peer],'before',()=>true,()=>{},()=>value,async v=>{if(v<0)throw Error('invalid');value=v});
  assert.deepEqual(seen,[0,1,1,1,1]);assert.equal(value,3);assert.equal(diagnostics.length,2);
});
test('stop during an awaited callback discards its patch and skips the next hook',async()=>{
  let stopped=false,calls=0,saved=0;
  const peer={script:{id:'cancel'},slots:[{phase:'before',index:1},{phase:'before',index:2}] as HookSlot[],notify(){},async call(){calls++;stopped=true;return {text:'late'}}};
  await assert.rejects(runRequestChain([peer],'before',()=>true,()=>{if(stopped)throw Error('stopped')},()=>({}),async()=>{saved++})!,/stopped/);
  assert.equal(calls,1);assert.equal(saved,0);
});
