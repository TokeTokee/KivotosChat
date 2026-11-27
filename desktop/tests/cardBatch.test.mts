import test from 'node:test';
import assert from 'node:assert/strict';
import {prepareCards,invalidCard,finalizedCards} from '../src/cardBatch.ts';
import {installationId,defaultCompanion,senderDevice} from '../src/companion.ts';
import {allowsFile,permits,defaultScope} from '../src/syncScope.ts';
import {applyContext} from '../src/contextSync.ts';
import {emptyWorkspace} from '../src/model.ts';
test('109 card drafts are independent, validate before commit, skip invalid and exclude removed cards',async()=>{
  const files=Array.from({length:109},(_,i)=>new File([JSON.stringify({spec:'chara_card_v3',data:{name:'角色',description:'设定'+i,first_mes:'你好 {{user}}'}})],i+'.json'));
  const progress:number[]=[];
  const {pages,issues}=await prepareCards([new File(['bad'],'损坏.json'),...files],'w','老师',n=>{progress.push(n);return true});
  assert.equal(progress.length,110);assert.equal(pages.length,109);assert.match(issues[0]!,/损坏.json/);
  pages[1]!.role.name='';assert.equal(invalidCard(pages),1);pages[1]!.role.name='编辑';
  pages.splice(0,1);assert.equal(invalidCard(pages),-1);
  const saved=finalizedCards(pages);assert.equal(saved.length,108);assert.equal(saved[0]!.name,'编辑');assert.equal(saved[0]!.persona,'设定1');
  assert.equal(saved[0]!.messages[0]!.text,'你好 老师');assert.equal(new Set(saved.map(r=>r.id)).size,108);
  assert.ok(saved.every(r=>senderDevice(r.id,installationId())==='desktop'&&r.id.startsWith(`${installationId().slice(0,8)}-${installationId().slice(8)}-8dc1`)));
  pages.splice(0);assert.deepEqual(finalizedCards(pages),[]);
});

test('file transfer assistant bypasses custom role sync filter and mirror calendar tombstone stays safe',()=>{
  const scope=defaultScope();
  scope.phone.roles=['only-one-role'];
  scope.desktop.roles=['only-one-role'];
  assert.equal(permits(scope,'phone','transfer/base/msg1',{id:'msg1',text:'hi',at:1}),true);
  assert.equal(allowsFile(scope,'phone','kivotos-file-transfer-assistant'),true);
  assert.equal(allowsFile(scope,'desktop','kivotos-file-transfer-assistant'),true);
  assert.equal(allowsFile(scope,'phone','other-role'),false);
  const work=emptyWorkspace();
  work.companion=defaultCompanion();
  work.companion.birthday='05-20';
  work.companion.festivalGreetingByIntensity={base:false,low:true,medium:true,high:true};
  assert.equal(applyContext(work,'calendar/base/profile',{id:'profile',birthday:'02-30'}),false);
  assert.equal(work.companion.birthday,'05-20');
  assert.equal(applyContext(work,'calendar/base/profile',null),true);
  assert.equal(work.companion.birthday,undefined);
  assert.equal(work.companion.festivalGreetingByIntensity,undefined);
});
