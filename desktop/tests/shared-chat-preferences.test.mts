import test from 'node:test';
import assert from 'node:assert/strict';
import {applyContext,contextRows,commonPrefs,trackPrefChanges} from '../src/contextSync.ts';
import {allowedHour,defaultCompanion,senderDevice,rememberedGrant} from '../src/companion.ts';
import {emptyWorkspace,newRole,roleMemories} from '../src/model.ts';
import {learnPlayedMemory} from '../src/conversationReview.ts';
test('independent settings merge without an untouched desktop publishing defaults',()=>{
 const desktop=emptyWorkspace(),phone=emptyWorkspace();
 assert.equal(contextRows(desktop).filter(r=>r.key.startsWith('pref/')).length,0);
 phone.companion={...defaultCompanion(),intensity:'base',background:true};
 for(const r of contextRows(phone))assert.equal(applyContext(desktop,r.key,r.value),true);
 assert.equal(desktop.companion?.intensity,'base');
 const before=commonPrefs(desktop);desktop.companion!.intensity='pro';trackPrefChanges(desktop,before);
 const row=contextRows(desktop).find(r=>r.key==='pref/base/intensity')!;
 assert.equal(row.value.v,'pro');assert.equal(applyContext(phone,row.key,row.value),true);assert.equal(phone.companion!.background,true);
});
test('multi-sentence preference is saved once with the exact evidence',()=>{
 const work=emptyWorkspace(),r=newRole('base','学姐');work.conversations.push(r);
 const m={id:'one',mode:'dialogue' as const,at:5,mine:true,text:'今天见。 我平时喜欢乌龙茶。'};
 r.messages.push(m);learnPlayedMemory(work,r,m);learnPlayedMemory(work,r,m);
 assert.equal(roleMemories(r).length,1);assert.equal(roleMemories(r)[0]?.text,'用户原话：我平时喜欢乌龙茶');
});
test('only the granted desktop owns the role after handoff',()=>{
 const grant={epoch:4,owner:'010203040506'};
 assert.equal(senderDevice('android-role','010203040506',grant),'desktop');
 assert.equal(senderDevice('android-role','abcdefabcdef',grant),'other');
 assert.equal(senderDevice('android-role','010203040506',{epoch:5,owner:'phone'}),'phone');
});

test('nickname, publishing choice and a cross-midnight window survive setting exchange',()=>{
 const source=emptyWorkspace(),target=emptyWorkspace(),role=newRole('base','学姐');
 source.conversations.push(role);target.conversations.push({...role});
 source.profile.name='老师';source.companion=defaultCompanion();
 source.companion.actors[role.id]={posts:true};
 Object.assign(source.companion.defaults,{start:23,startMinute:15,end:1,endMinute:5,focus:'茶'});
 for(const row of contextRows(source))assert.equal(applyContext(target,row.key,row.value),true);
 assert.equal(target.profile.name,'老师');assert.equal(target.companion?.actors[role.id]?.posts,true);
 const policy=target.companion!.defaults;assert.equal(policy.focus,'茶');
 assert.equal(allowedHour(policy,23,14),false);assert.equal(allowedHour(policy,23,15),true);
 assert.equal(allowedHour(policy,1,4),true);assert.equal(allowedHour(policy,1,5),false);
});
test('equal-epoch sender handoffs converge from both arrival orders',()=>{
 const cached=new Map<string,string>();
 const previous=Object.getOwnPropertyDescriptor(globalThis,'localStorage');
 Object.defineProperty(globalThis,'localStorage',{configurable:true,value:{getItem:(k:string)=>cached.get(k)??null,setItem:(k:string,v:string)=>cached.set(k,v)}});
 try{
  const phone={epoch:3,owner:'phone'},pc={epoch:3,owner:'010203040506'};
  for(const [a,b] of [[phone,pc],[pc,phone]] as const){
   cached.clear();rememberedGrant('role',a,true);assert.equal(rememberedGrant('role',b,true)?.owner,'phone');
   assert.equal(senderDevice('role','010203040506',pc),'phone');
  }
 } finally{if(previous)Object.defineProperty(globalThis,'localStorage',previous);else Reflect.deleteProperty(globalThis,'localStorage');}
});
