import {test} from 'node:test';
import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import {readStage,stageFactReference,stageBody} from '../src/storyStage.ts';
import {applySuggestion,stageSuggestion} from '../src/conversationReview.ts';
import {emptyWorkspace,newRole} from '../src/model.ts';
import {portableExport,portableImport} from '../src/deviceSync.ts';

test('bundled library contains 20 distinct presets, four real image files per outfit and playable shared assets',async()=>{
 const root=new URL('../public/stage-library/',import.meta.url);
 const m=JSON.parse(await readFile(new URL('manifest.json',root),'utf8'));
 assert.equal(new Set(m.characters.map(c=>c.name)).size,20);
 for(const n of ['天童爱丽丝','早濑优香','天童凯伊','阿罗娜','普拉娜'])assert.ok(m.characters.some(c=>c.name===n));
 for(const c of m.characters)for(const o of c.outfits){assert.equal(Object.keys(o.moods).length,4);for(const path of Object.values(o.moods)){const b=await readFile(new URL(String(path),root));assert.equal(b.toString('ascii',8,12),'WEBP');}}
 assert.deepEqual(new Set(m.shared.map(s=>s.kind)),new Set(['background','music','sound']));
 for(const a of m.shared){const b=await readFile(new URL(a.file,root));assert.ok(b.length>100);if(a.kind==='music')assert.equal(b.toString('ascii',0,4),'OggS');}
});
test('a published promise is private to its witnesses, only after acceptance, and a discarded reaction cannot establish it',()=>{
 const w=emptyWorkspace(),r=newRole('base','向导'),guest=newRole('base','来客'),away=newRole('base','路人');
 w.conversations.push(r,guest,away);
 const input={v:1,place:'图书馆',backdrop:'library',speaker:'来客',mood:'calm',line:'明天帮你还书。',narration:'向导收好了书。',choices:['谢谢。','不用了。'],onStage:['向导','来客'],event:{kind:'promise',quote:'明天帮你还书。'}};
 const frame=readStage(input);assert.ok(frame?.event);
 assert.equal(readStage({...input,line:'再见。'})?.event,undefined);
 const msg={id:'proof1',at:4,mode:'story' as const,mine:false,text:stageBody(frame),stage:frame};r.messages.push(msg);
 const review=stageSuggestion(w,r,msg);assert.equal(review?.subject,guest.id);assert.ok(review);r.reviews=[review];
 assert.equal(stageFactReference(w,r),'');applySuggestion(w,r,review);
 assert.ok(stageFactReference(w,r).includes(input.line));assert.ok(stageFactReference(w,guest).includes(input.line));assert.equal(stageFactReference(w,away),'');
 r.stagePreset='kivo-vol1/kivo-104';r.stageOutfit=1;
 const copy=emptyWorkspace();portableImport(copy,portableExport(w));assert.equal(copy.conversations.find(c=>c.id===r.id)?.stagePreset,r.stagePreset);
});
