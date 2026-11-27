import assert from 'node:assert/strict';
import {test} from 'node:test';
import {mockIPC,clearMocks} from '@tauri-apps/api/mocks';
import {useWorkspace} from '../src/useWorkspace.ts';
import {emptyWorkspace,newRole} from '../src/model.ts';

test('a document request enters chat immediately, can wait for routing, and a failed save restores the draft',async()=>{
  Object.defineProperty(globalThis,'window',{configurable:true,value:{}});
  const vm=useWorkspace(),work=emptyWorkspace(),room=newRole('base','测试');
  work.conversations=[room];work.selectedConversation=room.id;
  work.providers=[{id:'test',base:'http://localhost',model:'fixture',name:'test',hasKey:true}];
  work.defaultProvider='test';vm.data.value=work;vm.ready.value=true;
  let fail=false,generated=0;
  mockIPC(async cmd=>{if(cmd==='generate_reply')generated++;if(cmd==='save_workspace'&&fail)throw Error('磁盘写入失败');});
  try{
    vm.draft.value='创建个人简历';
    const send=vm.send(true);
    assert.equal(vm.draft.value,'');assert.equal(vm.selected.value?.messages.at(-1)?.text,'创建个人简历');
    const msg=await send;assert.ok(msg?.id);assert.equal(generated,0);
    fail=true;vm.draft.value='未落盘的消息';assert.equal(await vm.send(true),undefined);
    assert.equal(vm.draft.value,'未落盘的消息');assert.deepEqual(vm.selected.value?.messages.map(m=>m.id),[msg.id]);
    assert.match(vm.toast.value,/保存失败/);
  }finally{clearMocks();}
});
