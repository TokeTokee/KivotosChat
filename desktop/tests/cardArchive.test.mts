import test from 'node:test';
import assert from 'node:assert/strict';
import {zipSync,strToU8} from 'fflate';
import {prepareCards} from '../src/cardBatch.ts';
import {contextRows,applyContext} from '../src/contextSync.ts';
import {emptyWorkspace} from '../src/model.ts';
const card=strToU8(JSON.stringify({spec:'chara_card_v3',data:{name:'测试',description:'角色设定',creator_notes:'作者说明'}}));
test('ZIP associates signature sidecars while preserving original notes, skips broken and accepts mixed selection',async()=>{
 const zip=zipSync({'组/角色.json':card,'组/简介.txt':strToU8('  你好  '),'甲.json':card,'甲.txt':strToU8('甲签名'),'乙.json':card,'bad.json':strToU8('bad')});
 const {pages,issues}=await prepareCards([new File([new Uint8Array(zip)],'角色.zip'),new File([card],'单卡.json')],'base','我',()=>true);
 assert.deepEqual(pages.map(p=>p.role.bio),['你好','甲签名','','']);assert.equal(issues.length,1);assert.ok(pages.every(p=>p.role.cardNotes==='作者说明'));
});
test('transport messages round-trip outside the character and script catalog',()=>{
 const w=emptyWorkspace();const value={id:'a',text:'你好',at:1};assert.ok(applyContext(w,'transfer/base/a',value));assert.ok(contextRows(w).some(r=>r.key==='transfer/base/a'));assert.equal(w.conversations.length,0);
 assert.ok(applyContext(w,'transfer/base/a',{...value,text:'',cleared:true}));assert.equal(w.transferMessages?.a?.cleared,true);
});

import {calendarGreeting,defaultCompanion} from '../src/companion.ts';
test('birthday survives Base, festivals use each intensity setting and local calendar date',()=>{
 const cfg={...defaultCompanion(),birthday:'10-31',festivalGreetingByIntensity:{base:false,plus:true,pro:false}};
 const day=new Date('2026-10-31T01:01:00Z');
 assert.equal(calendarGreeting({...cfg,intensity:'base'},day)?.occasion,'生日');
 assert.equal(calendarGreeting({...cfg,intensity:'plus'},day)?.occasion,'生日、万圣节');
 assert.equal(calendarGreeting({...cfg,intensity:'pro',birthday:''},day),undefined);
 assert.equal(calendarGreeting(cfg,new Date('2026-10-31T00:59:00Z')),undefined);
});
