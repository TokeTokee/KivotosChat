import assert from 'node:assert/strict';
import {test} from 'node:test';
import {compareChatOrder,newChatTurn,observeRelayDate} from '../src/chatOrder.ts';
import {emptyWorkspace,newRole} from '../src/model.ts';
import {portableExport,portableImport,mergePortable} from '../src/deviceSync.ts';

test('alternating devices keep both group turns together across replays, clock skew and reversed packets',()=>{
  const work=emptyWorkspace(),role=newRole('base','群聊','group');
  work.conversations.push(role);
  const six=newChatTurn('six',[],20000);
  const seven=newChatTurn('seven',[{id:'six',turn:six,at:20000}],10000);
  const rows=[six,seven].flatMap((turn,i)=>[0,1,2].map(part=>{
    const id=part?turn.id+part:turn.id;
    return {key:'message/'+role.id+'/'+id,side:'android' as const,at:30000,value:{id,text:id,time:(i?10000:20000)+part,mine:part===0,mode:'dialogue',turn:{...turn,part}}};
  }));
  for(const row of [...rows].reverse())mergePortable(work,[row]);
  mergePortable(work,rows);
  const order=['six','six1','six2','seven','seven1','seven2'];
  assert.deepEqual(role.messages.map(m=>m.id),order);
  const other=emptyWorkspace();portableImport(other,portableExport(work));
  assert.deepEqual(other.conversations.find(r=>r.id===role.id)?.messages.sort(compareChatOrder).map(m=>m.id),order);
});
test('relay time calibrates new turns without a shared local history',()=>{
  observeRelayDate(new Date(60000).toUTCString(),89800,90200);
  assert.equal(newChatTurn('seven',[],92000).at,62500);
});
