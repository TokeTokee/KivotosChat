import {test} from 'node:test';
import assert from 'node:assert/strict';
import {emptyWorkspace,newRole,messagePrompt,branchWorld,type Message} from '../src/model.ts';
import {planTracks,planReference,savePlanMark,storyHandoff,stagePlanAudience,type PlanState} from '../src/storyPlans.ts';
import {memorySourceVersion} from '../src/memoryRecall.ts';
import {portableExport,portableImport} from '../src/deviceSync.ts';
const phone=(id:string,text:string,at:number,mine=true,replyTo?:string):Message=>({id,text,at,mine,replyTo,mode:'dialogue'});
function mark(m:Message,thread:string,title:string,state:PlanState,...told:string[]){
  return {...m,syncDetails:{planMark:{thread,title,state,told,version:memorySourceVersion(m.text),quote:m.text}}};
}
function fixture(){
  const work=emptyWorkspace(), a=newRole('base','向导'), b=newRole('base','搭档'), c=newRole('base','向导');
  work.conversations.push(a,b,c);return {work,a,b,c,rows:work.conversations};
}
test('parallel commitments follow actual quoted replies across intervening chatter and out-of-order imports',()=>{
  const {a,b,rows}=fixture();
  const root=mark(phone('x','周五去还书。',1),'book','还书','proposed',b.id);
  a.messages=[root,mark(phone('y','周末去听音乐。',2),'music','听音乐','proposed'),
    ...Array.from({length:310},(_,i)=>phone('f'+i,'好久没见',i+3)),
    phone('cancel','今天不去了。',317,false,'move'),phone('move','改到周六。',316,true,'yes'),
    phone('yes','好的，我带书。',315,false,'x'),phone('ask','要不要取消这次？',318,false,'y'),
    phone('question','改到周日吗',319,true,'y'),phone('late','好的！',320,false,'x'),phone('unlinked','改到周一。',322)];
  const tracks=planTracks(rows,'base',[a.id]);
  assert.deepEqual(tracks.find(t=>t.id==='book')?.steps.map(s=>s.mark.state),['proposed','agreed','changed','cancelled']);
  assert.equal(tracks.find(t=>t.id==='music')?.steps.length,1);
  assert.equal(planTracks(rows,'base',[b.id])[0]?.last.mark.state,'proposed');
  assert.equal(planTracks(rows,'base',[]).length,0);
});
test('knowledge, prompt chronology, playback stamps and mobile-story linking respect each message audience',()=>{
  const {work,a,b,c,rows}=fixture();
  a.messages=[mark(phone('book','去书店还书',5),'t','还书','agreed',b.id)];
  const initial=storyHandoff(a,true,rows).stamp;
  b.messages=[mark(phone('m','改到北门归还。',9),'t','还书','changed',a.id)];
  assert.notEqual(storyHandoff(a,true,rows).stamp,initial);
  assert.match(messagePrompt(work,a,'dialogue')[0]!.content,/已改期或改约 · 改到北门/);
  assert.doesNotMatch(messagePrompt(work,a,'dialogue','book')[0]!.content,/北门/);
  assert.doesNotMatch(messagePrompt(work,c,'dialogue')[0]!.content,/北门/);
  assert.equal(planReference(rows,a,true,[a.id,c.id]),'');
  assert.deepEqual(stagePlanAudience(rows,b,['向导']),[]);
  work.carryStoryContext=false;
  assert.doesNotMatch(messagePrompt(work,a,'story')[0]!.content,/北门/);
  b.messages[0]!.text+='刚才说错了。';
  assert.equal(storyHandoff(a,true,rows).stamp,initial);
});
test('explicitly named older plans can be recalled and each visible track includes the preceding evidence',()=>{
  const {a,rows}=fixture();
  a.messages=[mark(phone('a','周五去看展',1),'art','美术展','proposed'),mark(phone('b','改到周日。',2),'art','美术展','changed'),
    ...Array.from({length:10},(_,i)=>mark(phone('c'+i,'归还第'+i+'册',10+i),'other'+i,'预约'+i,'agreed'))];
  const text=planReference(rows,a,true,[a.id],'美术展在哪天？');
  assert.match(text,/先前「周五去看展」 → 已改期或改约 · 改到周日/);
  assert.equal(text.split('\n').length,7);
});
test('confirmed stage promises use the witnessed quote and stay separate from unconfirmed scenes',()=>{
  const {a,b,c,rows}=fixture(),line='明天我来还书。';
  const frame={place:'书店',backdrop:'library',speaker:a.name,mood:'calm',narration:'',line,choices:[],event:{kind:'promise',quote:line,target:'',label:''}} as const;
  a.messages=[{id:'e',text:line,at:1,mine:false,mode:'story',stage:{...frame,choices:[]},syncDetails:{speakerId:a.id,storyRecord:{state:'confirmed',fact:line,evidence:line,witnesses:[a.id],informed:[b.id]}}}];
  assert.equal(planTracks(rows,'base',[b.id],false)[0]?.last.mark.thread,'e-e');
  assert.equal(planTracks(rows,'base',[c.id]).length,0);
  a.messages[0]!.syncDetails!.storyRecord={state:'proposed',fact:line,evidence:line,witnesses:[a.id]};
  assert.equal(planTracks(rows,'base',[a.id]).length,0);
});
test('portable exchange and world branches preserve source evidence, with informed IDs local to each world',()=>{
  const {a,b,work,rows}=fixture();
  const m=phone('m','周五还书',1), marked=mark(m,'t','还书','agreed',b.id).syncDetails.planMark;
  a.messages=[m];savePlanMark(a,m,marked,marked.version,undefined);
  assert.throws(()=>savePlanMark(a,m,undefined,marked.version,undefined));
  const restored=emptyWorkspace();portableImport(restored,portableExport(work));
  assert.equal(planTracks(restored.conversations,'base',[b.id])[0]?.last.mark.quote,'周五还书');
  const ids=new Map<string,string>();branchWorld(work,'新分支',true,true,true,ids);
  const copy=rows.find(r=>r.id===ids.get(a.id))!;
  assert.equal(planTracks(rows,copy.world,[ids.get(b.id)!]).length,1);
  assert.equal(planTracks(rows,copy.world,[b.id]).length,0);
  savePlanMark(a,m,undefined,marked.version,marked);
  assert.equal(planTracks(rows,'base',[b.id]).length,0);
  assert.equal(planTracks(rows,copy.world,[ids.get(b.id)!]).length,1);
});
