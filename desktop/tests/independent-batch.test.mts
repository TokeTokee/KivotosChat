import test from 'node:test';
import assert from 'node:assert/strict';
import {makeBatch,submitBatch,readBatchStatus,batchInputs,batchKey} from '../src/independentBatch.ts';

test('independent creation persists five distinct immutable job ids and retries a lost acceptance without duplicating work',async()=>{
  const b=makeBatch('https://local.invalid','world','汇总\n制图\n提取\n解释\n排版',[{name:'数据.csv',text:'x\n1'}],'hermes','android','资料');
  assert.equal(new Set(b.tasks.map(t=>t.id)).size,5);
  const requests=new Map<string,object>(),sent:string[]=[];
  let saved='',lose=true;
  const save=async (value:typeof b)=>{saved=JSON.stringify(value);};
  const owner=async(body:Record<string,unknown>)=>{
    assert.equal(body.action,'create');assert.equal(body.generationBackend,'hermes');assert.equal(body.executionTarget,'android');
    assert.equal(body.hermesContext,'资料');assert.deepEqual(body.inputs,b.inputs);
    const id=String(body.id);assert.ok(JSON.parse(saved).tasks.some((t:{id:string})=>t.id===id));
    if(requests.has(id))assert.deepEqual(body,requests.get(id));
    sent.push(id);requests.set(id,body);
    if(lose && sent.length===2)throw new Error('lost response');
    return {accepted:true,id,duplicate:sent.filter(x=>x===id).length>1};
  };
  await assert.rejects(submitBatch(b,owner,save,()=>true),/lost/);
  assert.deepEqual(JSON.parse(saved).tasks.map((t:{accepted:boolean})=>t.accepted),[true,false,false,false,false]);
  lose=false;const recovered=JSON.parse(saved) as typeof b;
  await submitBatch(recovered,owner,save,()=>true);
  assert.equal(sent.length,6);assert.equal(requests.size,5);assert.equal(sent[1],sent[2]);assert.ok(recovered.tasks.every(t=>t.accepted));
  assert.throws(()=>batchInputs([{name:'a.csv',text:'x'.repeat(6001)}]));
  assert.throws(()=>batchInputs([{name:'../a.csv',text:'x'}]));assert.throws(()=>makeBatch('s','w','a\nb\nc\nd\ne\nf',[],'cloud','auto'));
  assert.notEqual(await batchKey('s','w'),await batchKey('s2','w'));assert.notEqual(await batchKey('s','w'),await batchKey('s','w2'));
});
test('only matching owner status receipts and verifiable artifacts are accepted',async()=>{
  const b=makeBatch('s','w','a',[],'cloud','auto'),id=b.tasks[0]!.id;
  const f={jobId:crypto.randomUUID(),idx:1,size:12,name:'产物.csv',sha256:'f'.repeat(64)};
  const job={id,title:'a',state:'complete',displayState:'repaired',error:'',files:[f]};
  const statuses=await readBatchStatus(b,async body=>{assert.deepEqual(body,{action:'mobile-status',ids:[id]});return {mobileTaskStatusVersion:1,jobs:[job]};});
  assert.deepEqual(statuses[id]?.files,[f]);
  for(const broken of [{...job,id:'foreign'},{...job,files:[{...f,sha256:'oops'}]}]){
    await assert.rejects(readBatchStatus(b,async()=>({mobileTaskStatusVersion:1,jobs:[broken]})));
  }
  await assert.rejects(submitBatch(b,async()=>({id:'stale',accepted:true}),async()=>{},()=>true));
  assert.equal(b.tasks[0]!.accepted,false);
});
