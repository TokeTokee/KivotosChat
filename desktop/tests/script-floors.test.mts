import assert from 'node:assert/strict';
import {test} from 'node:test';
import {editScriptMessages} from '../src/chatScriptRecords.ts';
import {emptyWorkspace,newRole,messagePrompt} from '../src/model.ts';
import {clearDisplayed,displayedActions,setDisplayedActions,setDisplayRange,withinDisplayRange} from '../src/scriptDisplay.ts';
import {portableExport,portableImport,mergePortable} from '../src/deviceSync.ts';

test('narrator and hide state persist through native edits, prompts and device exchange',()=>{
  const work=emptyWorkspace(),role=newRole('base','测试');
  work.conversations.push(role);
  role.messages=editScriptMessages(role,'dialogue',{op:'append',changes:[
    {role:'system',name:'旁白',text:'图书馆开门了'},
    {role:'user',name:'我',text:'只留在记录里',hidden:true}
  ]});
  const [scene,skipped]=role.messages;
  const prompt=messagePrompt(work,role,'dialogue');
  assert.ok(prompt.some(m=>m.role==='system'&&m.content==='图书馆开门了'));
  assert.ok(!JSON.stringify(prompt).includes(skipped!.text));
  const other=emptyWorkspace();
  portableImport(other,portableExport(work));
  const copy=other.conversations.find(r=>r.id===role.id)!;
  assert.equal(copy.messages.find(m=>m.id===scene!.id)?.scriptSystem,true);
  assert.equal(copy.messages.find(m=>m.id===skipped!.id)?.scriptHidden,true);
  assert.throws(()=>editScriptMessages(role,'dialogue',{op:'replace',changes:[
    {id:skipped!.id,before:skipped!.text,beforeHidden:false,hidden:true}
  ]}));
  role.messages=editScriptMessages(role,'dialogue',{op:'replace',changes:[
    {id:skipped!.id,before:skipped!.text,beforeHidden:true,hidden:false}
  ]});
  assert.ok(messagePrompt(work,role,'dialogue').some(m=>m.role==='user'&&m.content===skipped!.text));
  mergePortable(other,[{key:'message/'+role.id+'/'+skipped!.id,side:'android',at:12345,value:{id:skipped!.id,time:skipped!.at,mode:'dialogue',mine:true,text:skipped!.text}}]);
  assert.ok(!copy.messages.find(m=>m.id===skipped!.id)?.scriptHidden);
});


test('independent script panels scope their actions and viewed floors to the native room',()=>{
  const room='actor:dialogue',other='actor:story',calls:string[]=[];
  const button=(id:string,disabled=false)=>({id,label:'选择',disabled});
  setDisplayedActions('one',room,'m','original',[button('1')],id=>calls.push('one:'+id));
  setDisplayedActions('two',room,'m','original',[button('2',true)],id=>calls.push('two:'+id));
  setDisplayRange('one',room,['m','n']);
  setDisplayRange('two',room,['n','p']);
  try{
    assert.equal(withinDisplayRange(room,'m'),false);
    assert.equal(withinDisplayRange(room,'n'),true);
    assert.equal(withinDisplayRange(other,'m'),true);
    const actions=displayedActions(room,'m','original');
    actions.forEach(a=>a.run());
    assert.deepEqual(calls,['one:1']);
    assert.deepEqual(displayedActions(other,'m','original'),[]);
    assert.deepEqual(displayedActions(room,'m','edited'),[]);
    clearDisplayed('two');
    assert.equal(withinDisplayRange(room,'m'),true);
    assert.equal(displayedActions(room,'m','original').length,1);
  }finally{clearDisplayed('one');clearDisplayed('two')}
  assert.equal(withinDisplayRange(room,'unseen'),true);
  assert.deepEqual(displayedActions(room,'m','original'),[]);
});
