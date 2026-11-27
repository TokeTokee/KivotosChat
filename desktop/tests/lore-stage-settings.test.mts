import {readScope} from '../src/syncScope.ts';
import test from 'node:test';
import assert from 'node:assert/strict';
import {emptyWorkspace,newRole,messagePrompt} from '../src/model.ts';
import {stageRouteEnabled,maySendStagePacket,type DeviceFile} from '../src/deviceSync.ts';
test('a room may disable both shared and private world lore in either mode',()=>{
  const w=emptyWorkspace(),r=newRole('base','角色');
  w.conversations.push(r);
  const row={id:'shared',title:'书',keys:'',text:'测试共享世界设定',enabled:true};
  w.worlds[0]!.lore=[row];r.lore=[{...row,id:'local',text:'测试会话专属设定'}];
  for(const mode of ['dialogue','story'] as const){
    delete r.loreEnabled;
    const prompt=JSON.stringify(messagePrompt(w,r,mode));
    assert.ok(prompt.includes(row.text));assert.ok(prompt.includes(r.lore[0]!.text));
    r.loreEnabled=false;
    assert.ok(!JSON.stringify(messagePrompt(w,r,mode)).includes(row.text));
  }
});
test('stage ZIP transfer is opt in per route and tier',()=>{
  const s={tier:3 as const,code:'',server:'',token:''};
  assert.ok(!stageRouteEnabled(s,false)&&!stageRouteEnabled(s,true));
  assert.ok(stageRouteEnabled({...s,stageWifi:true},false)&&!stageRouteEnabled({...s,stageWifi:true},true));
  assert.ok(stageRouteEnabled({...s,stageServer:true},true)&&!stageRouteEnabled({...s,stageServer:true,tier:2},true));
  assert.ok(!stageRouteEnabled({...s,stageWifi:true,tier:1},false));
});
test('server-only pack uses the relay even while LAN carries messages, and a block follows its request',()=>{
  const s={tier:3 as const,code:'',server:'https://relay.test',token:'test',stageWifi:true,stageServer:true};
  const scope=readScope(null);
  const file:DeviceFile={id:'f',name:'pack.zip',size:650000,digest:'a'.repeat(64),auto:false,owner:'android',stageRoutes:2,stagePack:'demo',edition:1,wanted:'w'};
  assert.ok(!maySendStagePacket(file,s,scope,false,true));
  assert.ok(maySendStagePacket(file,s,scope,true,false));
  file.stageRoutes=3;
  assert.ok(!maySendStagePacket(file,s,scope,true,false));
  file.demand={offset:0,request:'r',cloud:true};
  assert.ok(maySendStagePacket(file,s,scope,true,false));
  assert.ok(!maySendStagePacket(file,s,scope,false,true));
  assert.ok(!maySendStagePacket(file,{...s,stageServer:false},scope,true,true));
});
