import test from 'node:test';
import assert from 'node:assert/strict';
import { mockIPC, clearMocks } from '@tauri-apps/api/mocks';
import { eligibleActors, onlinePolicy, defaultCompanion, eligiblePost, newPost, desktopRoleId, installationId, senderDevice, welcomeDue } from '../src/companion.ts';
import { binding, configureHosting, maintainHosting, canContact } from '../src/cloudCompanion.ts';
import { activeTier } from '../src/remoteBackend.ts';
import { newRole, emptyWorkspace, importAndroid, snapshot, readDesktopBackup, forkForThisDesktop, type Workspace } from '../src/model.ts';
import { useWorkspace } from '../src/useWorkspace.ts';
import { createRenderer,ref } from 'vue';
import { useCompanion } from '../src/useCompanion.ts';

test('ownership survives backup, Android migration and partitions without granting a second desktop',()=>{
  const work=emptyWorkspace(), role=newRole('base','本人'), config=defaultCompanion();
  const install=installationId(), noon=new Date(2026,0,15,12).getTime();
  work.conversations.push(role);
  importAndroid(work,{conversations:[{id:'cc6bc821-90f3-430b-bc03-f230b317432e',name:'手机创建'}]});
  const restored=readDesktopBackup(snapshot(work));
  assert.deepEqual(eligibleActors(restored,config,install,noon).map(r=>r.id),[role.id]);
  assert.deepEqual(eligibleActors(restored,config,'other-install',noon),[]);
  assert.equal(senderDevice(restored.conversations[1]!.id,install),'phone');
  assert.equal(senderDevice(desktopRoleId(),'separate-install'),'other');
  work.selectedWorld='other'; assert.deepEqual(eligibleActors(work,config,install,noon),[]);
});
test('random comment cap excludes directed responses and welcome pacing honors the target',()=>{
  const role=newRole('base','A'), conf=defaultCompanion(), post=newPost('local-user','base','A',conf);
  post.welcomeTarget=2;post.randomLimit=2;
  assert.equal(welcomeDue(post,conf,post.at),true);
  post.comments.push({id:'first',author:role.id,name:'A',text:'A',at:post.at});
  assert.equal(welcomeDue(post,conf,post.at+1000),false);
  post.comments.push({id:'reply',author:role.id,name:'A',text:'B',at:post.at,direct:true});
  assert.equal(eligiblePost(post,role,conf),true);
  post.comments.push({id:'last',author:role.id,name:'A',text:'C',at:post.at});
  assert.equal(eligiblePost(post,role,conf),false);
  assert.equal(welcomeDue(post,conf,post.at+30*60000),false);
});

test('offline fork maps conversations, histories, relationships, chapters and post ownership without transferring originals',()=>{
  const work=emptyWorkspace(),cfg=defaultCompanion(),install=installationId();
  const other='abcdef012345'===install?'012345abcdef':'abcdef012345';
  const a=newRole('base','手机角色'),b=newRole('base','外部桌面角色'),group=newRole('base','小组','group');
  a.id=crypto.randomUUID();
  b.id=other.slice(0,8)+'-'+other.slice(8)+'-8dc1'+crypto.randomUUID().slice(18);
  a.notes='值日安排';a.pinned.story=true;a.readAt.story=45;
  a.messages.push({id:'msg',text:'走吧',mode:'story',mine:false,at:45});
  group.members=[a.id,b.id];work.conversations.push(a,b,group);
  work.drafts[a.id+':story']='今晚见';
  work.posts=[{...newPost(a.id,'base','今晚',cfg,false),roleLikes:{[b.id]:'同伴'}}];
  work.relations=[{from:a.id,to:b.id,label:'朋友',detail:'同桌',use:true},
    {from:a.id,to:'local-user',label:'师生',detail:'指导',use:true}];
  work.chapters=[{id:'ch',world:'base',title:'一章',note:'细节',refs:[a.id+'/msg'],updated:45}];
  work.companion={...cfg,actors:{[b.id]:{posts:true}}};
  const original=JSON.stringify(work),branch=forkForThisDesktop(work,a.id,'分支');
  const copied=branch.conversations.filter(r=>r.world===branch.selectedWorld),ca=copied.find(r=>r.name===a.name)!,cb=copied.find(r=>r.name===b.name)!;
  assert.equal(JSON.stringify(work),original);assert.equal(branch.selectedConversation,ca.id);
  assert.deepEqual(branch.conversations.slice(0,3),work.conversations);
  assert.equal(ca.notes,a.notes);assert.deepEqual(ca.pinned,a.pinned);assert.deepEqual(ca.messages,a.messages);
  assert.equal(branch.drafts[ca.id+':story'],'今晚见');assert.equal(branch.companion?.actors[cb.id]?.posts,true);
  assert.deepEqual(copied.find(r=>r.kind==='group')?.members,[ca.id,cb.id]);
  assert.ok(branch.relations.some(r=>r.from===ca.id && r.to===cb.id && r.detail==='同桌'));
  assert.ok(branch.relations.some(r=>r.from===ca.id && r.to==='local-user' && r.label==='师生'));
  assert.deepEqual(branch.chapters?.at(-1)?.refs,[ca.id+'/msg']);
  assert.equal(senderDevice(branch.posts.at(-1)!.id,install),'desktop');
  assert.deepEqual(branch.posts.at(-1)?.roleLikes,{[cb.id]:'同伴'});
  assert.equal(senderDevice(ca.id,install),'desktop');assert.equal(senderDevice(ca.id,other),'other');
  assert.equal(senderDevice(a.id,install),'phone');assert.equal(senderDevice(b.id,other),'desktop');
  const noon=new Date(2026,0,1,12).getTime();
  assert.deepEqual(eligibleActors(branch,cfg,install,noon).map(r=>r.id),[cb.id]); // A has a draft.
  assert.equal(eligibleActors(branch,cfg,other,noon).length,0);
  branch.selectedWorld='base';
  assert.deepEqual(eligibleActors(branch,cfg,other,noon).map(r=>r.id),[b.id]);
  assert.throws(()=>forkForThisDesktop(branch,a.id,'分支'),/名称/);
  assert.throws(()=>forkForThisDesktop(branch,ca.id,'另一分支'),/当前世界线/);
  assert.equal(readDesktopBackup(snapshot(branch)).worlds.length,2);
});

test('concurrent fork and sync write serialize, and edits during a save survive on disk',async()=>{
  Object.defineProperty(globalThis,'window',{configurable:true,value:{}});
  const work=emptyWorkspace(),role=newRole('base','手机创建');role.id=crypto.randomUUID();work.conversations.push(role);
  const store=useWorkspace();store.data.value=work;
  const writes:Workspace[]=[];
  let release: (()=>void)|undefined, onWrite: (()=>void)|undefined;
  mockIPC(async(cmd,args)=>{
    if(cmd!=='save_workspace')throw new Error('unexpected IPC '+cmd);
    writes.push(snapshot((args as {data:Workspace}).data));
    if(onWrite){const signal=onWrite;onWrite=undefined;signal();await new Promise<void>(r=>{release=r;});}
  });
  try{
    const expected=JSON.stringify(store.data.value);
    const one=forkForThisDesktop(store.data.value,role.id,'一'),two=forkForThisDesktop(store.data.value,role.id,'二');
    const both=await Promise.allSettled([store.applySyncedWorkspace(one,expected),store.applySyncedWorkspace(two,expected)]);
    assert.deepEqual(both.map(r=>r.status),['fulfilled','rejected']);
    assert.equal(writes.length,1);assert.equal(store.data.value.selectedWorld,one.selectedWorld);
    const before=JSON.stringify(store.data.value), remote=snapshot(store.data.value);
    remote.theme='dark';
    const started=new Promise<void>(r=>{onWrite=r;});
    const replacing=store.applySyncedWorkspace(remote,before);
    await started;
    store.data.value.profile.name='刚编辑';release!();
    await assert.rejects(replacing,/保留/);
    assert.equal(store.data.value.theme,'system');assert.equal(writes.at(-1)?.theme,'system');
    assert.equal(writes.at(-1)?.profile.name,'刚编辑');
  } finally {clearMocks();Reflect.deleteProperty(globalThis,'window');}
});
test('draft save queued during a sync commit persists the merged workspace',async()=>{
  Object.defineProperty(globalThis,'window',{configurable:true,value:{}});
  const store=useWorkspace();
  store.data.value=emptyWorkspace();
  const remote=snapshot(store.data.value);
  remote.profile.name='来自手机';
  const writes:Workspace[]=[];
  let started!:()=>void,release!:()=>void;
  const began=new Promise<void>(resolve=>started=resolve);
  const gate=new Promise<void>(resolve=>release=resolve);
  let done!:()=>void;
  const saved=new Promise<void>(resolve=>done=resolve);
  mockIPC(async(cmd,args)=>{
    assert.equal(cmd,'save_workspace');
    writes.push(snapshot((args as {data:Workspace}).data));
    if(writes.length===1){started();await gate;}else done();
  });
  try{
    store.persist(false);
    const merge=store.applySyncedWorkspace(remote);
    await began;
    await new Promise(resolve=>setTimeout(resolve,410));
    release();
    await merge;
    await saved;
    assert.deepEqual(writes.map(w=>w.profile.name),['来自手机','来自手机']);
  }finally{release();clearMocks();Reflect.deleteProperty(globalThis,'window');}
});

test('lost hosting receipt, confirmed lease, duplicate inbox and expiry across sleep',async()=>{
  const storage=new Map<string,string>();
  Object.defineProperty(globalThis,'localStorage',{configurable:true,value:{getItem:(k:string)=>storage.get(k)??null,setItem:(k:string,v:string)=>storage.set(k,v)}});
  Object.defineProperty(globalThis,'document',{configurable:true,value:{hidden:false}});
  Object.defineProperty(globalThis,'window',{configurable:true,value:{}});
  const work=emptyWorkspace(),role=newRole('base','R'),cfg=defaultCompanion();work.conversations.push(role);
  let shouldFail=true,enabled=true,requests=0;
  const clock=Date.now, start=clock();
  mockIPC((cmd,args)=>{
    if(cmd==='sync_read_local')return {tier:3,server:'https://example.invalid'};
    const a=args as {service:string;body:{ids:string[];enabled:boolean}};
    if(a.service==='outreach-presence')return {presenceVersion:1,online:true,leaseSeconds:90,ids:a.body.ids};
    if (a.service) requests++;
    if(a.service==='outreach-sync'){enabled=a.body.enabled;if(shouldFail)throw new Error('receipt lost');}
    return {state:{enabled},messages:[{id:'srv-a',text:'第一句[[next]]第二句',mode:'dialogue',time:start}]};
  });
  try{
    await assert.rejects(configureHosting(role,work,cfg,true,()=>true));
    assert.equal(binding(role.id)?.confirmed,false);assert.equal(canContact(role.id),false);
    shouldFail=false;
    await configureHosting(role,work,cfg,true,()=>true);assert.equal(canContact(role.id),false);
    await maintainHosting(work,cfg,()=>true,async()=>{},()=>true);
    assert.equal(canContact(role.id),true);assert.deepEqual(role.messages.map(m=>m.id),['srv-a','srv-a-part-1']);
    Date.now=()=>start+200000;assert.equal(canContact(role.id),false);
    cfg.intensity='base';
    await maintainHosting(work,cfg,()=>true,async()=>{},()=>true);
    assert.equal(enabled,false);
    assert.equal(binding(role.id)?.enabled,true);
    assert.equal(binding(role.id)?.effectiveEnabled,false);
    Date.now=()=>start+300000;
    cfg.intensity='plus';
    await maintainHosting(work,cfg,()=>true,async()=>{},()=>true);
    assert.equal(enabled,true);
    assert.equal(binding(role.id)?.effectiveEnabled,true);
    await configureHosting(role,work,cfg,false,()=>true);assert.equal(canContact(role.id),true);
    assert.equal(role.messages.length,2);
    Date.now=()=>start+400000;
    const pausedRequests=requests;
    role.messages[0]!.text='暂停后新增的私聊';
    await maintainHosting(work,cfg,()=>true,async()=>{},()=>true);
    assert.equal(requests,pausedRequests);
  } finally {
    Date.now=clock;activeTier.value=1;clearMocks();
    Reflect.deleteProperty(globalThis,'localStorage');Reflect.deleteProperty(globalThis,'document');Reflect.deleteProperty(globalThis,'window');
  }
});

test('remote-only proactive delivery renews during a slow model and inbox call, discarding a response when its grant was lost',async()=>{
  const realTime=Date.now, realInterval=globalThis.setInterval;
  let now=new Date(2026,0,1,12).getTime(),pulse:()=>void=()=>{};
  Date.now=()=>now;
  globalThis.setInterval=((callback:()=>void)=>{pulse=callback;return 0}) as typeof setInterval;
  const values=new Map<string,string>();
  Object.defineProperty(globalThis,'window',{configurable:true,value:{}});
  Object.defineProperty(globalThis,'document',{configurable:true,value:{hidden:false,hasFocus:()=>true}});
  Object.defineProperty(globalThis,'localStorage',{configurable:true,value:{getItem:(key:string)=>values.get(key)??null,setItem:(key:string,v:string)=>values.set(key,v)}});
  const flush=()=>new Promise<void>(r=>setTimeout(r,0));
  const renderer=createRenderer({insert(){},remove(){},createElement:()=>({}),createText:()=>({}),createComment:()=>({}),
    setText(){},setElementText(){},parentNode:()=>null,nextSibling:()=>null,patchProp(){}});
  try {
    for(const [kind,loseGrant] of [['hermes',false],['openclaw',false],['hermes',true]] as const) {
      const source=emptyWorkspace(),old=newRole('base','迁移角色');old.id=crypto.randomUUID();
      old.remoteBackend={kind,provider:kind==='openclaw'?'gateway':undefined};source.conversations.push(old);
      if(kind==='openclaw')source.providers.push({id:'gateway',name:'网关',base:'https://gateway.invalid',model:'openclaw/main',hasKey:true});
      const work=ref(forkForThisDesktop(source,old.id,'电脑分支'));
      const role=work.value.conversations.find(r=>r.id===work.value.selectedConversation)!;
      const cfg=defaultCompanion();cfg.chance=0;cfg.defaults.start=cfg.defaults.end=0;
      work.value.companion=cfg;
      work.value.contactRuntime={[role.id]:{day:new Date(now).toLocaleDateString('en-CA'),due:now-1,used:0}};
      let allow=true,receipts=0,submitted=0,releaseModel=()=>{},releaseInbox=()=>{};
      mockIPC(async(cmd,args)=>{
        if(cmd==='sync_read_local')return {tier:3,server:'https://example.invalid'};
        const a=args as {service:string;body:{ids:string[];id:string;thread:string;action:string};model?:string};
        if(a.service==='outreach-presence') {receipts++;return {presenceVersion:1,ids:allow?a.body.ids:[],online:true,leaseSeconds:90};}
        if(a.service==='outreach-inbox')await new Promise<void>(resolve=>{releaseInbox=resolve;});
        if(a.service?.startsWith('outreach-'))return {state:{enabled:true},messages:[]};
        if(a.body?.action==='hermes-list')return {schema:'kivotos-hermes-mobile-v1',worker:{connected:true,ready:true}};
        if(a.body?.action==='hermes-chat-submit' || cmd==='generate_reply') {
          if(cmd==='generate_reply')assert.equal(a.model,'openclaw/main');
          submitted++;
          await new Promise<void>(resolve=>{releaseModel=resolve;});
          return cmd==='generate_reply'?'已抵达':{job:{id:a.body.id,thread:a.body.thread,state:'completed',output:'已抵达'}};
        }
        throw new Error('unexpected '+cmd);
      });
      await configureHosting(role,work.value,cfg,true,()=>true);
      const app=renderer.createApp({setup(){useCompanion(work,ref(true),ref(''),ref({}),()=>undefined,async()=>{});return ()=>null;}});
      app.mount({});
      try {
        await flush();assert.equal(receipts,1);
        pulse();await flush();assert.equal(submitted,1);
        for(let i=0;i<3;i++) {
          now+=20000;allow=!(loseGrant && i===0);
          pulse();await flush();
        }
        assert.equal(receipts,4);assert.equal(canContact(role.id),true);
        assert.equal(work.value.contactRuntime![role.id]!.used,0);
        releaseModel();await flush();
        assert.equal(role.messages.length,loseGrant?0:1);
        assert.equal(work.value.contactRuntime![role.id]!.used,loseGrant?0:1);
      } finally {releaseInbox();releaseModel();await flush();app.unmount();}
    }
  } finally {
    Date.now=realTime;globalThis.setInterval=realInterval;activeTier.value=1;clearMocks();
    for(const key of ['window','document','localStorage'])Reflect.deleteProperty(globalThis,key);
  }
});

test('usage intensity never overwrites either schedule or the per-role opt-out',()=>{
  const cfg=defaultCompanion();
  const custom={...cfg.defaults,min:11,max:42};
  cfg.actors.example={enabled:false,custom};
  cfg.offline={...custom,min:50,max:70};
  cfg.intensity='plus';
  assert.deepEqual(onlinePolicy(cfg,'example'),{...custom,min:30,max:60,limit:8});
  assert.equal(cfg.offline.min,50);
  cfg.intensity='base';
  assert.deepEqual(eligibleActors(emptyWorkspace(),cfg,'pc',Date.now()),[]);
  cfg.intensity='pro';
  assert.deepEqual(onlinePolicy(cfg,'example'),custom);
  assert.equal(cfg.actors.example.enabled,false);
});
