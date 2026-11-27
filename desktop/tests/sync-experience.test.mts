import { mockIPC, clearMocks } from '@tauri-apps/api/mocks';
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { connectionInfo, parseConnectionInfo, appendReport, reportText, syncProblem, syncBackoff } from '../src/syncExperience.ts';
import { promptFacts, sceneConflict, sceneRevision } from '../src/strictStory.ts';
import { emptyWorkspace, newRole, temporaryConversation, eraseFloors, messagePrompt } from '../src/model.ts';
import { mergePortable, wireKeys, syncDesktop, portableExport, portableImport, previewPortable, setDownloadPaused, transferOrder, type DeviceFile } from '../src/deviceSync.ts';

test('connection information is portable and never includes server credentials', () => {
  const code = 'ab'.repeat(32);
  const link = connectionInfo('172.29.105.141:18766', code);
  assert.deepEqual(parseConnectionInfo('  ' + link + '\n'), { address: '172.29.105.141:18766', code });
  assert.equal(new URL(link).searchParams.size, 3);
  assert.throws(() => parseConnectionInfo(link + '&code=' + code));
  assert.throws(() => parseConnectionInfo(link + '&token=secret'));
  assert.throws(() => parseConnectionInfo(link.replace('18766', '80')));
});

test('pairing rejects public hosts, ambiguous URLs and malformed keys', () => {
  for (const address of ['8.8.8.8:18766', '192.168.1.999:18766', 'example.org:18766', '172.32.1.1:18766'])
    assert.throws(() => connectionInfo(address, 'a'.repeat(64)));
  const link = connectionInfo('192.168.1.8:18766', 'a'.repeat(64));
  for (const value of [link.replace('//pair', '//pair/path'), link + '#fragment', link.replace('v=1', 'v=2'), link.slice(0, -1)])
    assert.throws(() => parseConnectionInfo(value));
});

test('journal is bounded, avoids identical polling noise, and reports pending files truthfully', () => {
  const first = { at: 1000, route: 'wifi' as const, pending: 0, bytes: 0, files: 1 };
  const history = [first];
  assert.equal(appendReport(history, {...first, at: 2000}), history);
  assert.equal(appendReport(history, {...first, files: 0, at: 2000}).length, 2);
  assert.equal(appendReport(Array.from({length: 40}, (_, at) => ({...first, at})), {...first, at: 70000}).length, 40);
  assert.match(reportText(first), /1 个文件等待传输/);
  assert.doesNotMatch(reportText(first), /已同步/);
  assert.doesNotMatch(reportText({...first, files: 0, route: 'waiting'}), /已同步/);
});

test('diagnostic text cannot echo URL secrets, chat text or pairing codes', () => {
  const secret = 'private-token-123';
  for (const detail of ['https://server.test/?token=' + secret, '401 ' + secret, '配对 ' + secret, '文件 ' + secret])
    assert.ok(!syncProblem(new Error(detail)).includes(secret));
  assert.deepEqual([1,2,3,4,5,6].map(syncBackoff), [5000,10000,20000,40000,60000,60000]);
});

test('import preview never changes live records and catches unresolved world references', () => {
  const source = emptyWorkspace();
  const role = newRole('base', '图书管理员');
  role.messages.push({id:'message1',mode:'dialogue',mine:true,text:'手机消息',at:1});
  source.conversations.push(role);
  const target = emptyWorkspace();
  const before = JSON.stringify(target);
  const data = portableExport(source);
  const result = previewPortable(target, data);
  assert.deepEqual(result.counts, [0,1,1,0,0,0,0,0,0]);
  assert.equal(result.kept, 1);
  assert.equal(JSON.stringify(target), before);
  assert.equal(portableImport(target, data), result.added);
  assert.equal(previewPortable(target, data).added, 0);
  const broken = structuredClone(data);
  broken.events.find(row => row.key.startsWith('room/'))!.value.world = 'missing';
  assert.throws(() => previewPortable(emptyWorkspace(), broken));
});

test('pausing a download invalidates old replies and resuming keeps durable offset', () => {
  const file: DeviceFile = {id:crypto.randomUUID(),name:'large.bin',size:1048576,digest:'a'.repeat(64),auto:false,owner:'android',offset:524288,wanted:crypto.randomUUID()};
  const old = file.wanted;
  setDownloadPaused(file, true);
  assert.equal(file.wanted, undefined);
  assert.equal(file.offset, 524288);
  assert.deepEqual(transferOrder([file]), []);
  setDownloadPaused(file, false);
  assert.notEqual(file.wanted, old);
  assert.equal(file.offset, 524288);
  assert.equal(transferOrder([file]).length, 1);
});

test('multiple downloads and uploads take turns instead of starving later files', () => {
  const template: DeviceFile = {id:'a',name:'a',size:1024,digest:'a'.repeat(64),auto:false,owner:'android',wanted:crypto.randomUUID()};
  const rows: DeviceFile[] = [{...template,servedAt:20},{...template,id:'b',servedAt:10},
    {...template,id:'c',owner:'desktop',wanted:undefined,demand:{offset:0,request:crypto.randomUUID()},servedAt:5}];
  assert.deepEqual(transferOrder(rows).map(row=>row.id), ['c','b','a']);
  rows[2]!.servedAt = 30;
  assert.deepEqual(transferOrder(rows).map(row=>row.id), ['b','a','c']);
});

for (const [lan, relay, expected] of [[true,true,'wifi'],[true,false,'wifi'],[false,true,'server'],[false,false,'error']] as const) {
  test(`Pro independently reports LAN=${lan}, relay=${relay}`, async () => {
    Object.defineProperty(globalThis, 'window', { configurable: true, value: {} });
    mockIPC((command, args) => {
      if (command === 'sync_read_local') return null;
      if (command === 'sync_write_local') return;
      assert.equal(command, 'sync_exchange');
      const remote = Boolean((args as {server?: string}).server);
      if (remote && !relay) throw Error('401');
      if (!remote && !lan) throw Error('port busy');
      return { phone: !remote, done: [], accepted: [], received: [] };
    });
    try {
      const work = emptyWorkspace();
      const reports: import('../src/syncExperience.ts').SyncReport[] = [];
      await syncDesktop({tier:3, code:'ac'.repeat(32), server:'https://relay.test', token:'fixture'},
        () => work, async () => {}, () => true, async report => { reports.push(report); });
      assert.equal(reports[0]?.route, expected);
      assert.equal(reports[0]?.relay,relay);
      if (!relay) assert.match(reports[0]?.problem ?? '', /服务器令牌/);
    } finally { clearMocks(); }
  });
}

for(const relayOnly of [false,true])test(`${relayOnly?'Server':'Wi-Fi'} sends each saved bubble while inbound records stay unacknowledged until commit`,async()=>{
  Object.defineProperty(globalThis,'window',{configurable:true,value:{}});
  const code='82'.repeat(32),keys=await wireKeys(code),id='11'.repeat(32),enc=new TextEncoder();
  let work=emptyWorkspace();
  const room=newRole('base','向导');work.conversations.push(room);
  const desktopBranch=temporaryConversation(room,'story');work.conversations.push(desktopBranch);
  const incoming=[
    {key:'room/phone-branch',at:Date.now(),side:'android',value:{id:'phone-branch',name:'向导',world:'base',temporary:true,temporaryMode:'story'}},
    {key:'message/phone-branch/m1',at:Date.now(),side:'android',value:{id:'m1',mine:true,time:1,text:'独立剧情',mode:'story'}},
    {key:'message/'+room.id+'/peer',at:Date.now(),side:'android',value:{id:'peer',mine:true,time:Date.now(),text:'对端也发来一句',mode:'dialogue'}}];
  let sentBranch=false;
  const nonce=crypto.getRandomValues(new Uint8Array(12));
  const body=await crypto.subtle.encrypt({name:'AES-GCM',iv:nonce,additionalData:enc.encode('android:'+id)},keys.cipher,enc.encode(JSON.stringify(incoming)));
  const packet={id,file:false,data:Buffer.concat([nonce,new Uint8Array(body)]).toString('base64')};
  const received:string[]=[],cache=new Map();let acked=false,commits=0,canReceive=false;
  mockIPC(async(cmd,args)=>{
    const a=args as any;
    if(cmd==='sync_read_local')return structuredClone(cache.get(a.name)??null);
    if(cmd==='sync_write_local'){cache.set(a.name,structuredClone(a.value));return;}
    assert.equal(cmd,'sync_exchange');
    if(a.body.scopeHello)return {scopeVersion:1};
    for(const row of a.body.put){
      const bytes=Buffer.from(row.data,'base64');
      const clear=await crypto.subtle.decrypt({name:'AES-GCM',iv:bytes.subarray(0,12),additionalData:enc.encode('desktop:'+row.id)},keys.cipher,bytes.subarray(12));
      for(const item of JSON.parse(new TextDecoder().decode(clear))){
        if(item.key==='room/'+desktopBranch.id)sentBranch=item.value.temporary===true && item.value.temporaryMode==='story';
        if(item.key.startsWith('message/'+room.id+'/'))received.push(item.value.text);
      }
    }
    if(a.body.ack.includes(id)){assert.ok(commits>0);acked=true;}
    return {phone:true,done:a.body.check,accepted:[],received:acked?[]:[packet]};
  });
  const run=()=>syncDesktop({tier:relayOnly?3:2,code,server:relayOnly?'https://relay.test':'',token:relayOnly?'fixture':'',relayOnly},()=>work,async next=>{assert.ok(canReceive);work=next;commits++;},()=>true,undefined,undefined,()=>canReceive);
  try{
    for(const [i,text] of ['你好','第一句','第二句'].entries()){
      room.messages.push({id:'msg'+i,mode:'dialogue',at:Date.now(),mine:i===0,text});
      await run();
      assert.equal(received[i],text);assert.equal(acked,false);assert.equal(commits,0);
    }
    canReceive=true;await run();assert.ok(acked);
    assert.equal(sentBranch,true);
    const phoneBranch=work.conversations.find(r=>r.id==='phone-branch');
    assert.equal(phoneBranch?.temporary,true);assert.equal(phoneBranch?.messages[0]?.text,'独立剧情');
    assert.deepEqual(work.conversations[0].messages.map(m=>m.text).sort(),['你好','第一句','第二句','对端也发来一句'].sort());
  }finally{clearMocks();}
});

test('server-only sync sends no LAN exchanges and checks the authenticated relay',async()=>{
  Object.defineProperty(globalThis,'window',{configurable:true,value:{}});
  let checks=0;
  mockIPC((command,args)=>{
    if(command==='sync_read_local')return null;
    if(command==='sync_write_local')return;
    assert.equal(command,'sync_exchange');
    assert.equal((args as {server:string}).server,'https://relay.test');
    checks++;return {accepted:[],done:[],received:[]};
  });
  try{
    const work=emptyWorkspace();
    const settings={tier:3 as const,code:'ac'.repeat(32),server:'https://relay.test',token:'fixture',relayOnly:true};
    const {probeSyncRoute}=await import('../src/deviceSync.ts');
    await probeSyncRoute(settings,true);
    await assert.rejects(probeSyncRoute(settings,false),/仅服务器/);
    await syncDesktop(settings,()=>work,async()=>{},()=>true);
    assert.ok(checks>=3);
  }finally{clearMocks();}
});

test('temporary story branches retain their lane and quotes through exchange without applying shared scenes',()=>{
  const source=emptyWorkspace();
  const world={id:'branch',parent:'base',name:'支线',about:'',created:1,strict:true,scene:{revision:1,place:'咖啡厅',time:'19:30',cast:['guide'],facts:'闭店',from:'guide',updated:1}};
  source.worlds.push(world);
  const guide=newRole(world.id,'向导');guide.id='guide';
  guide.messages.push({id:'m1',at:1,mine:true,mode:'story',text:'来了'}, {id:'m2',at:2,mine:false,mode:'story',replyTo:'m1',text:'请坐',sceneRevision:1}, {id:'m3',at:3,mine:true,mode:'dialogue',text:'短信'});
  const branch=temporaryConversation(guide,'story');
  source.conversations.push(guide,branch);
  assert.equal(branch.messages.length,2);
  assert.notEqual(branch.messages[0].id,'m1');
  assert.equal(branch.messages[1].replyTo,branch.messages[0].id);
  assert.equal(branch.messages[1].sceneRevision,undefined);
  assert.ok(sceneConflict(world,guide,'story','我到了车站'));
  assert.equal(sceneConflict(world,branch,'story','我到了车站'),null);
  assert.equal(sceneRevision(source,branch,'story'),null);
  assert.equal(promptFacts(source,branch),'');
  branch.messages[1].syncDetails={strictScene:{id:'external',opening:true,position:{location:'车站'},present:[branch.id]}};
  const target=emptyWorkspace();
  portableImport(target,portableExport(source));
  const imported=target.conversations.find(r=>r.id===branch.id)!;
  assert.equal(imported.temporary,true);assert.equal(imported.temporaryMode,'story');
  assert.equal(imported.messages[1].replyTo,imported.messages[0].id);
  assert.equal(target.worlds.find(w=>w.id==='branch')?.scene,undefined);
  assert.equal(portableImport(target,portableExport(source)),0);
});

test('deleted floors disappear from prompts and from a peer applying deletion records',()=>{
  const work=emptyWorkspace(),role=newRole('base','向导');
  work.conversations.push(role);
  role.messages=[
    {id:'first',mode:'dialogue',mine:true,at:1,text:'removed-fixture-content'},
    {id:'second',mode:'dialogue',mine:false,at:2,text:'收到',replyTo:'first'},
    {id:'third',mode:'story',mine:true,at:3,text:'保留'},
  ];
  const peer=structuredClone(work);
  eraseFloors(role,new Set(['first']));
  mergePortable(peer,[{key:'message/'+role.id+'/first',at:5,side:'android',value:null}]);
  for(const [state,room] of [[work,role],[peer,peer.conversations.find(r=>r.id===role.id)!]] as const){
    assert.deepEqual(room.messages.map(m=>m.id),['second','third']);
    assert.equal(room.messages[0]?.replyTo,undefined);
    assert.ok(!JSON.stringify(messagePrompt(state,room,'dialogue')).includes('removed-fixture-content'));
  }
});
