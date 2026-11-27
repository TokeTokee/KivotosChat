import assert from 'node:assert/strict';
import { test } from 'node:test';
import { assistantEnabled, branchWorld, emptyWorkspace, findMessages, importAndroid, latest, messagePrompt, newRole, readDesktopBackup, roleMemories, roomOrder, setRoleMemories, type HistoryFilter } from '../src/model.ts';
import { sceneConflict, statedPlace, type Scene } from '../src/strictStory.ts';
import { forkAtMessage, forkAtSceneEvent } from '../src/model.ts';
import { segmentCount, splitChat, typingDelay, groupLines, mentionedMembers } from '../src/chatRhythm.ts';
import { androidGroupSource, sourceMessage, mentionsInWorld, readingBoundary } from '../src/groupConversations.ts';

test('older text-only moments retain reactions on restore and remain visible in the full feed',()=>{
  const w=emptyWorkspace();
  w.posts.push({id:'old',world:'base',author:'local-user',text:'老动态',at:10,liked:true,
    comments:[{id:'c',name:'我',text:'原有评论',at:11}]});
  const post=readDesktopBackup(JSON.parse(JSON.stringify(w))).posts[0]!;
  assert.equal(post.saved,false);assert.equal(post.photoKey,undefined);assert.equal(post.text,'老动态');
  assert.equal(post.liked,true);assert.equal(post.comments[0]?.text,'原有评论');
});

test('private continuation resolves its exact group source, honors revoke and branch scope, and never feeds private replies into groups',()=>{
  const w=emptyWorkspace(), actor=newRole('base','向导'), group=newRole('base','班会','group');
  w.conversations.push(actor,group);group.members.push(actor.id);
  group.messages.push({id:'origin',mode:'dialogue',at:1,mine:false,text:'共同值班',speaker:'向导'});
  const ref={group:group.id,target:actor.id,message:'origin'};
  actor.messages.push({id:'private',mode:'dialogue',at:2,mine:true,text:'只对你说',groupSource:ref});
  assert.equal(sourceMessage(w,actor,ref)?.message.text,'共同值班');
  assert.match(JSON.stringify(messagePrompt(w,actor,'dialogue')),/班会 · 向导：共同值班/);
  assert.doesNotMatch(JSON.stringify(messagePrompt(w,group,'dialogue')),/只对你说/);
  assert.deepEqual(androidGroupSource('group-private:'+JSON.stringify({sourceGroup:group.id,target:actor.id,sources:[{id:'origin'}]})),ref);
  const copied=branchWorld(w,'另一线',true,true);
  const peer=w.conversations.find(r=>r.world===copied.id&&r.kind==='role')!;
  assert.equal(sourceMessage(w,peer,ref),undefined);
  assert.equal(sourceMessage(w,peer,peer.messages[0]!.groupSource)?.group.world,copied.id);
  group.messages[0]!.revoked=true;
  assert.doesNotMatch(JSON.stringify(messagePrompt(w,actor,'dialogue')),/共同值班/);
});

test('mentions isolate worlds and unread status; reading boundary is captured only on return to unread messages',()=>{
  const w=emptyWorkspace(),room=newRole('base','群','group');w.profile.name='Sensei';w.conversations.push(room);
  room.messages.push({id:'old',mode:'dialogue',at:1,mine:false,text:'准备出发。'},
    {id:'new',mode:'dialogue',at:2,mine:false,text:'＠Sensei 在吗？'},
    {id:'revoked',mode:'dialogue',at:3,mine:false,text:'@老师！',revoked:true},
    {id:'not',mode:'dialogue',at:4,mine:false,text:'@SenseiSomeone hello'});
  assert.deepEqual(mentionsInWorld(w).map(r=>r.message.id),['new']);
  w.readMentions=[room.id+'/new']; assert.equal(mentionsInWorld(w)[0]!.unread,false);
  room.readAt.dialogue=1;assert.equal(readingBoundary(room,'dialogue'),'old');
  room.readAt.dialogue=4;assert.equal(readingBoundary(room,'dialogue'),'');
  w.selectedWorld='elsewhere';assert.equal(mentionsInWorld(w).length,0);
});
import type { StageFrame } from '../src/storyStage.ts';
import { memoryEvidenceCurrent, learnPlayedMemory, saveGroundedReviews, applySuggestion, readSuggestions, reviewPrompt, readLoreBook, matchingLore } from '../src/conversationReview.ts';

test('chat bursts preserve text, use short weighted turns, and group mentions restrict parsed speakers',()=>{
  assert.deepEqual([.01,.44,.8,.95,.999].map(segmentCount),[1,2,3,4,5]);
  assert.deepEqual(splitChat('可以。\n等我一会。\n到了。',2),['可以。\n等我一会。','到了。']);
  assert.deepEqual(splitChat('先到门口。等我。',3),['先到门口。','等我。']);
  assert.ok(typingDelay('长一些的内容')>typingDelay('好'));
  const a=newRole('base','阿罗'),b=newRole('base','阿罗娜');
  assert.deepEqual(mentionedMembers('只想听 @阿罗娜 回答',[a,b]),[b]);
  assert.throws(()=>groupLines('阿罗：好。',[b.name]));
  assert.deepEqual(groupLines('阿罗娜：好的。\n阿罗：我也来。',[a.name,b.name]).map(m=>m.speaker),[b.name,a.name]);
});

test('suggestions require intact original evidence, target this room, detect intervening edits, and respect affinity opt-out',()=>{
  const w=emptyWorkspace(),r=newRole('base','向导');
  w.conversations.push(r);
  const m={id:'source',mode:'dialogue' as const,mine:false,at:1,text:'明天起我们搭班。'};
  r.messages.push(m);
  const item={kind:'relationship',subject:r.id,target:'local-user',value:'值班搭档',source:m.id,quote:'我们搭班'};
  const read=(data:unknown)=>readSuggestions(JSON.stringify({items:[data]}),w,r,'dialogue',[m]);
  assert.equal(read({...item,quote:'并没有说过'}).length,0);
  assert.equal(read({...item,target:'nonmember'}).length,0);
  r.reviews=read(item);
  assert.equal(r.reviews.length,1);
  w.relations.push({from:r.id,to:'local-user',label:'朋友',use:true,detail:''});
  assert.throws(()=>applySuggestion(w,r,r.reviews![0]!));
  w.relations=[];
  applySuggestion(w,r,r.reviews[0]!);
  assert.equal(w.relations[0]?.label,item.value);
  r.affinityScore=81;
  const review=reviewPrompt(w,r,'dialogue',[m]);
  assert.ok(JSON.parse(review.at(-1)!.content).actors.every((actor:Record<string,unknown>)=>!Object.hasOwn(actor,'score')));
  assert.doesNotMatch(review[0]!.content,/亲密程度/);
  assert.throws(()=>reviewPrompt(w,r,'dialogue',[m],true));
  r.messages[0]!.revoked=true;
  assert.throws(()=>applySuggestion(w,r,r.reviews![0]!));
});

test('group analysis keeps private member memories out and scopes lore to current lane',()=>{
  const w=emptyWorkspace(),r=newRole('base','一'),group=newRole('base','群','group');
  group.members=[r.id];w.conversations.push(r,group);
  setRoleMemories(r,[{id:'private',topic:'隐私',text:'单人保密事实'}]);
  assert.doesNotMatch(JSON.stringify(reviewPrompt(w,group,'dialogue',[])),/单人保密事实/);
  const rows=readLoreBook({entries:[{title:'雪日',content:'室内集合',keys:['雪'],secondary:['门口'],selective:true,scope:'story'}]});
  assert.equal(matchingLore(rows,'雪','story').length,0);
  assert.equal(matchingLore(rows,'雪 门口','dialogue').length,0);
  assert.equal(matchingLore(rows,'雪 门口','story')[0]?.text,'室内集合');
});

test('historical branch keeps earlier messages and removes later knowledge and social state',()=>{
  const w=emptyWorkspace(),r=newRole('base','向导');
  r.created=1;w.conversations.push(r);
  r.messages.push({id:'old',mode:'story',at:5,mine:false,text:'抵达门口'},
    {id:'new',mode:'story',at:6,mine:true,text:'走进屋里'});
  r.notes='后来知道的线索';r.affinityScore=60;r.lore=[{id:'l',title:'提示',text:'结局',keys:'',enabled:true}];
  const b=forkAtMessage(w,r,r.messages[0]!,'过去'),copy=w.conversations.find(c=>c.world===b.id)!;
  assert.deepEqual(copy.messages.map(m=>m.id),['old']);
  assert.equal(copy.notes,'');assert.equal(copy.affinityScore,undefined);assert.equal(copy.lore,undefined);
  assert.equal(r.notes,'后来知道的线索');
});
test('standalone scene branch takes the exact selected event, including cast without prior chats and no future scene at the same timestamp',()=>{
  const w=emptyWorkspace(), source=branchWorld(w,'严格线',false,false);source.strict=true;
  const actor=newRole(source.id,'向导');w.conversations.push(actor);
  const first={revision:1,place:'教室',time:'早晨',cast:[actor.id],from:actor.id,facts:'窗户开着',updated:20};
  const later={...first,revision:2,place:'食堂',facts:'已经吃饭'};
  source.scene=later;
  source.sceneEvents=[{id:'first',before:null,after:first,transition:''},{id:'second',before:first,after:later,transition:'放学后'}];
  actor.messages.push({id:'future',at:20,mode:'story',sceneRevision:2,mine:true,text:'食堂里见'});
  const branch=forkAtSceneEvent(w,source,'first','早晨');
  const copy=w.conversations.find(r=>r.world===branch.id)!;
  assert.equal(copy.messages.length,0);assert.deepEqual(branch.scene?.cast,[copy.id]);
  assert.equal(branch.scene?.facts,'窗户开着');assert.equal(branch.sceneEvents?.length,1);
  assert.equal(source.scene?.facts,'已经吃饭');assert.throws(()=>forkAtSceneEvent(w,source,'first','异地'));
});
import { readCharacterCard, tableRows } from '../src/docText.ts';
import { mergePortable, portableExport, portableImport, previewPortable, wireKeys } from '../src/deviceSync.ts';

test('late reactions to a deleted post are acknowledged, unknown parents fail, and recreation permits new reactions',()=>{
  const w=emptyWorkspace(),parent='post/base/local-user/p';
  const row=(key:string,value:Record<string,unknown>|null,at:number)=>({key,value,at,side:'android' as const});
  const post=row(parent,{id:'p',text:'动态',time:1},1);
  const comment=row('comment/base/local-user/p/c',{id:'c',author:'local-user',text:'评论',name:'我',time:4},4);
  const like=row('like/base/local-user/p/local-user',{id:'local-user',name:'我'},5);
  assert.throws(()=>mergePortable(w,[like]));
  mergePortable(w,[post]);
  const seen={};
  assert.equal(mergePortable(w,[comment,row(parent,null,3),like],seen).length,3);
  assert.equal(w.posts.length,0);
  const deleted={[parent]:''};
  assert.equal(mergePortable(w,[{...comment,at:6},{...like,at:7}],seen,deleted).length,2);
  assert.equal(mergePortable(w,[{...comment,at:6}],seen,deleted).length,0);
  assert.equal(w.posts.length,0);
  assert.throws(()=>mergePortable(w,[{...like,key:'like/base/local-user/unknown/local-user'}],seen,deleted));
  assert.throws(()=>mergePortable(w,[{...like,value:{id:'wrong'},at:9}],seen,deleted));
  mergePortable(w,[{...post,at:8},{...like,at:10}],seen,deleted);
  assert.equal(w.posts.length,1);assert.equal(w.posts[0]!.liked,true);
});

test('world-scoped chapter and social events retain concurrent replies, likes and references', () => {
  const w=emptyWorkspace();
  w.posts.push({id:'p',world:'base',author:'local-user',at:5,text:'动态',liked:true,comments:[
    {id:'a',text:'先发',name:'我',at:6,author:'local-user'}]});
  w.chapters=[{id:'c',world:'base',title:'第一章',note:'',refs:['r/m'],updated:7}];
  const clone=emptyWorkspace();
  portableImport(clone,portableExport(w));
  assert.equal(clone.chapters?.[0]?.title,'第一章');
  clone.posts[0]!.comments.push({id:'b',text:'电脑回复',name:'我',at:8,replyTo:'a'});
  w.posts[0]!.comments.push({id:'d',text:'手机回复',name:'我',at:9,replyTo:'a'});
  portableImport(w,portableExport(clone));
  assert.deepEqual(w.posts[0]!.comments.map(c=>c.id),['a','b','d']);
  assert.equal(w.posts[0]!.liked,true);
  const branch=branchWorld(w,'另一个世界',false,false);
  assert.ok(!portableExport(w,branch.id).events.some(e=>e.key.startsWith('chapter/')||e.key.startsWith('post/')));
});

test('scoped exchange lists only the selected world and eligible relationships', () => {
  const w = emptyWorkspace();
  const role = newRole('base', '甲');
  w.conversations.push(role);
  w.relations.push({ from: 'local-user', to: role.id, label: '朋友', detail: '信任', use: true });
  const branch = branchWorld(w, '支线', true, false);
  const copy = w.conversations.find(r => r.world === branch.id)!;
  copy.messages.push({ id: 'next', mine: false, mode: 'story', text: '到了', at: 10 });
  const pack = portableExport(w, branch.id);
  const empty = emptyWorkspace();
  const preview = previewPortable(empty, pack);
  assert.deepEqual(preview.worlds, ['支线']);
  assert.deepEqual(preview.counts, [1, 1, 1, 0, 1, 0, 0, 0, 0]);
  assert.equal(preview.story, 1);
  assert.equal(preview.dialogue, 0);
  assert.equal(portableImport(empty, pack), preview.added);
  assert.equal(empty.conversations[0]!.id, copy.id);
  assert.equal(empty.relations.length, 1);
  assert.ok(!JSON.stringify(pack).includes(role.id));
  assert.throws(() => portableExport(w, 'missing'));
});

test('profile and proactive messages survive exchange, edits from older peers and desktop restore', () => {
  const w = emptyWorkspace();
  w.worlds[0]!.affinityEnabled = true;
  const role = newRole('base', '向导');
  Object.assign(role, { signature: '记得带伞', palette: 'green', affinityScore: 79 });
  role.messages.push({ id: 'msg', text: '早安', mine: false, proactive: true, mode: 'dialogue', at: 100 });
  w.conversations.push(role);
  const restored = emptyWorkspace();
  portableImport(restored, portableExport(w));
  const peer = restored.conversations[0]!;
  assert.equal(peer.signature, '记得带伞');
  assert.equal(peer.palette, 'green');
  assert.equal(restored.worlds[0]!.affinityEnabled, true);
  const meta = portableExport(restored).events.find(row => row.key.startsWith('room/'))!;
  const withoutNewFields = { ...meta.value };
  for (const k of ['signature','palette','affinityScore']) delete withoutNewFields[k];
  mergePortable(restored, [{...meta, side:'android', value:withoutNewFields}]);
  assert.equal(peer.signature, '记得带伞');
  assert.equal(peer.affinityScore, 79);
  assert.match(JSON.stringify(messagePrompt(restored, peer, 'dialogue')), /79\/100/);
  restored.worlds[0]!.affinityEnabled = false;
  assert.doesNotMatch(JSON.stringify(messagePrompt(restored, peer, 'story')), /79\/100|好感/);
  portableImport(restored, portableExport(w));
  assert.equal(restored.worlds[0]!.affinityEnabled, false);
  const reopened = readDesktopBackup(structuredClone(restored));
  assert.equal(portableExport(reopened).events.find(e => e.key.endsWith('/msg'))!.value.status, 'proactive');
  mergePortable(restored, [{...meta, side:'android', value:{...meta.value, affinityScore:null, signature:''}}]);
  assert.equal(peer.affinityScore, null);
  assert.equal(peer.signature, '');
});

test('forking without knowledge erases wire memories and scores, preserving originals', () => {
  const w = emptyWorkspace(); const r = newRole('base', '乙');
  r.syncMemories = [{ id: 'memo', text: '私密记忆' }];
  r.syncNotes = r.notes = '私密记忆';
  r.affinityScore = 88;
  w.conversations.push(r);
  const branch = branchWorld(w, '空记忆', true, true, false);
  assert.doesNotMatch(JSON.stringify(portableExport(w, branch.id)), /私密记忆|affinityScore/);
  assert.equal(r.syncMemories.length, 1);
});

test('Android backup memories keep stable IDs, disabled notes and evidence; legacy local notes survive an incoming memory', () => {
  const w = emptyWorkspace();
  importAndroid(w, {conversations:[{id:'guide', name:'向导', memories:[
    {id:'m1',topic:'集合',text:'图书馆集合',createdAt:1,updatedAt:2,pinned:true,sourceIds:['q1'],autoEvidence:[{messageId:'q1',quote:'图书馆'}]},
    {id:'m2',topic:'旧约定',text:'停止引用',createdAt:1,updatedAt:3,enabled:false},
  ]}]});
  const role = w.conversations[0]!;
  assert.equal(role.notes, '图书馆集合');
  assert.equal(roleMemories(role).length, 2);
  assert.deepEqual(roleMemories(role)[0]!.sourceIds, ['q1']);
  const other = emptyWorkspace();
  const copy = newRole('base','向导'); copy.id = 'guide'; copy.notes = '本机笔记'; other.conversations.push(copy);
  portableImport(other, portableExport(w));
  assert.match(copy.notes, /本机笔记/); assert.match(copy.notes, /图书馆集合/);
  assert.ok(!copy.notes.includes('停止引用'));
  setRoleMemories(copy, roleMemories(copy).map(m => m.id === 'm1' ? {...m,enabled:false} : m));
  assert.equal(copy.notes, '本机笔记');
  assert.equal(portableExport(other).events.filter(e => e.key.startsWith('memory/')).length, 3);
});

test('history filters both modes and senders in the selected world and excludes withdrawn text', () => {
  const w = emptyWorkspace(); const room = newRole('base', '书友群');
  room.messages = [
    {id:'d', mode:'dialogue', mine:false, speaker:'向导', text:'书店见', at:20, favorite:true, proactive:true},
    {id:'s', mode:'story', mine:true, text:'书店', at:30},
    {id:'r', mode:'story', mine:true, text:'绝密', at:40, revoked:true},
  ];
  w.conversations.push(room);
  const branch = branchWorld(w, '支线', true, true);
  w.selectedWorld = 'base';
  const filter: HistoryFilter = { query:'书店', lane:'all', sender:'all', favorites:false, proactive:false };
  assert.deepEqual(findMessages(w, filter).map(hit => hit.message.id), ['s','d']);
  assert.deepEqual(findMessages(w, {...filter, query:'向导 书店', favorites:true, proactive:true, sender:'role'}).map(hit => hit.message.id), ['d']);
  assert.equal(findMessages(w, {...filter, query:'绝密'}).length, 0);
  w.selectedWorld = branch.id;
  assert.notEqual(findMessages(w, {...filter, lane:'story', sender:'mine'})[0]!.role.id, room.id);
});

test('branch story evidence binds actors, departures and related people to the new world', () => {
  const w = emptyWorkspace();
  const role = newRole('base','成员');
  role.messages.push({id:'event',text:'到达',mode:'story',mine:false,at:1,syncDetails:{
    speakerId:role.id, strictScene:{id:'stamp',present:[role.id,'local-user'],departed:[role.id]},
    storyRecord:{state:'confirmed',revision:'old',witnesses:[role.id],informed:['local-user'],moves:[{actor:role.id}],
      relation:{first:'local-user',second:role.id}}}});
  w.conversations.push(role);
  const fork = branchWorld(w, '副本', true, true, true);
  const copied = w.conversations.find(r => r.world === fork.id)!;
  const record = JSON.stringify(copied.messages[0]!.syncDetails);
  assert.ok(record.includes(copied.id));
  assert.ok(!record.includes(role.id) && !record.includes('"stamp"') && !record.includes('"old"'));
  assert.ok(record.includes('local-user'));
  assert.ok(JSON.stringify(role.messages).includes('"stamp"'));
});

test('portable exchange keeps stable role and message IDs, branch isolation and local edits', () => {
  const first = emptyWorkspace();
  const room = newRole('base', '向导');
  room.notes = '在图书馆汇合。';
  room.messages.push({ id: 'first', mode: 'dialogue', mine: true, text: '你好', at: 100 });
  first.conversations.push(room);
  const fork = branchWorld(first, '分支', true, false);
  const other = first.conversations.find(row => row.world === fork.id)!;
  other.messages.push({ id: 'first', mode: 'story', mine: false, text: '这是另一条世界线', at: 200 });
  const portable = portableExport(first);
  const second = emptyWorkspace();
  assert.ok(portableImport(second, portable) >= 5);
  assert.equal(second.conversations.length, 2);
  assert.equal(second.conversations.find(row => row.id === other.id)?.messages[0]?.text, '这是另一条世界线');
  assert.equal(second.conversations.find(row => row.id === room.id)?.notes, '在图书馆汇合。');
  second.conversations[0]!.messages[0]!.text = '我在本机改过';
  assert.equal(portableImport(second, portable), 0);
  assert.equal(second.conversations[0]!.messages[0]!.text, '我在本机改过');
});

test('pair-code keys differ by purpose and reject an incomplete code', async () => {
  const key = await wireKeys('00'.repeat(32));
  assert.match(key.pair, /^[a-f0-9]{64}$/);
  assert.notEqual(key.pair, key.lanKey);
  assert.equal(key.cipher.algorithm.name, 'AES-GCM');
  await assert.rejects(() => wireKeys('123'));
});

test('repeat Android imports retain stable IDs and do not overwrite desktop changes', () => {
  const work = emptyWorkspace();
  const backup = {
    conversations: [
      { id: 'alpha', name: '向导', worldline: { id: 'base' }, messages: [
        { id: 'm1', mode: 'dialogue', mine: true, text: '手机上的消息', time: 200 },
        { id: 'm2', mode: 'story', text: '手机上的剧情', time: 100 },
      ] },
      { id: 'beta', name: '另一角色', worldline: { id: 'branch-one', name: '分支', parent: 'base' }, messages: [] },
    ],
    relationships: [{ first: 'alpha', second: 'local-user', label: '同事', chatEnabled: true }],
  };
  assert.deepEqual(importAndroid(work, backup), { roles: 2, worlds: 1, messages: 2, posts: 0 });
  work.conversations[0]!.name = '电脑改过';
  assert.deepEqual(importAndroid(work, backup), { roles: 0, worlds: 0, messages: 0, posts: 0 });
  assert.equal(work.conversations[0]!.name, '电脑改过');
  assert.equal(latest(work.conversations[0]!, 'dialogue')?.text, '手机上的消息');
  assert.equal(work.relations.length, 1);
});

test('story and phone sorting and branch copies are separate', () => {
  const work = emptyWorkspace();
  const alpha = newRole('base', '向导');
  const beta = newRole('base', '同学');
  alpha.messages.push({ id: 'a', mode: 'story', text: '旧世界线的剧情', mine: true, at: 10 });
  beta.messages.push({ id: 'b', mode: 'dialogue', text: '新手机消息', mine: false, at: 20 });
  work.conversations.push(alpha, beta);
  work.relations.push({ from: alpha.id, to: beta.id, label: '同事', detail: '已确认', use: true });
  assert.equal(roomOrder(work.conversations, 'story')[0]?.id, alpha.id);
  assert.equal(roomOrder(work.conversations, 'dialogue')[0]?.id, beta.id);
  const branch = branchWorld(work, '分支', true, false);
  const copies = work.conversations.filter(role => role.world === branch.id);
  assert.equal(copies.length, 2);
  assert.ok(copies.every(role => !role.messages.length && role.id !== alpha.id && role.id !== beta.id));
  assert.equal(work.relations.length, 2);
  assert.ok(work.relations.some(edge => copies.some(role => role.id === edge.from)));
});

test('story prompt carries dialogue only with the preference enabled and ignores revoked messages', () => {
  const work = emptyWorkspace();
  const role = newRole('base', '咖啡师');
  role.messages = [
    { id: 'm1', mode: 'dialogue', mine: true, text: '在咖啡厅门口碰头', at: 100 },
    { id: 'm2', mode: 'story', mine: false, text: '无效台词', revoked: true, at: 200 },
  ];
  assert.match(messagePrompt(work, role, 'story', undefined, true)[0]!.content, /咖啡厅门口碰头/);
  work.carryStoryContext = false;
  assert.doesNotMatch(JSON.stringify(messagePrompt(work, role, 'story', undefined, true)), /咖啡厅门口碰头|无效台词/);
  assert.throws(() => readDesktopBackup({ version: 1, worlds: [] }), /格式不受支持/);
});

test('strict scenes gate cross-room arrivals, location and chronology, while dialogue is free', () => {
  const work = emptyWorkspace();
  const branch = branchWorld(work, '严格测试', false, false);
  branch.strict = true;
  const present = newRole(branch.id, '在场角色');
  const absent = newRole(branch.id, '另一角色');
  work.conversations.push(present, absent);
  assert.match(sceneConflict(branch, present, 'story', '我到了档案室')?.reason ?? '', /先确认/);
  const scene: Scene = { revision: 1, place: '档案室', time: '2027-04-12 10:30', cast: [present.id], facts: '卷宗已经封存', from: present.id, updated: 1 };
  branch.scene = scene;
  assert.match(sceneConflict(branch, absent, 'story', '和你见面')?.reason ?? '', /当前不在场/);
  assert.match(sceneConflict(branch, present, 'story', '我来到了阅览室')?.reason ?? '', /阅览室/);
  assert.match(sceneConflict(branch, present, 'story', '时间 2027-04-12 09:30，我等你')?.reason ?? '', /早于/);
  assert.match(sceneConflict(branch, present, 'story', '时间 2027-04-12 12:30，我等你')?.reason ?? '', /推进/);
  assert.equal(sceneConflict(branch, absent, 'dialogue', '我到了阅览室'), null);
  assert.equal(statedPlace('我没到阅览室。我们准备去档案室。'), undefined);
  assert.match(messagePrompt(work, present, 'story')[0]!.content, /卷宗已经封存/);
  assert.doesNotMatch(messagePrompt(work, absent, 'story')[0]!.content, /卷宗已经封存/);
});

test('Android scene import seeds the original strict branch without overwriting desktop changes', () => {
  const work = emptyWorkspace();
  const role = {
    id: 'alpha',
    name: '向导',
    worldline: { id: 'source-alpha', name: '严格', strict: true },
    messages: [{
      id: 'm1', mode: 'story', mine: true, text: '在档案室', time: 200,
      strictScene: { id: 's1', position: { location: '档案室', time: '10:00' }, present: ['alpha'], openedAt: 190, momentText: '封存卷宗' },
    }],
  };
  importAndroid(work, { conversations: [role] });
  const world = work.worlds.find(item => item.id === 'source-alpha')!;
  assert.equal(world.strict, true);
  assert.deepEqual(world.scene?.cast, ['alpha']);
  assert.equal(world.scene?.place, '档案室');
  world.scene!.facts = '本地补充';
  importAndroid(work, { conversations: [role] });
  assert.equal(world.scene?.facts, '本地补充');
});

test('CSV preview preserves quotes and newlines, character import reads core fields only', () => {
  assert.deepEqual(tableRows('a,b\r\n"x,""y""","multi\nline"\r\n', ','), [['a', 'b'], ['x,"y"', 'multi\nline']]);
  const result = readCharacterCard(JSON.stringify({ spec: 'chara_card_v2', data: {
    name: '向导', description: '角色设定', personality: '安静', first_mes: '欢迎', system_prompt: '应忽略', extensions: { arbitrary: '应忽略' },
  } }));
  assert.equal(result.persona, '角色设定\n\n安静');
  assert.equal(result.greeting, '欢迎');
  assert.throws(() => readCharacterCard('{"spec":"unknown","name":"无效"}'));
});
import { chapterLines, chapterMarkdown } from '../src/chapters.ts';

test('notebook rereads live sources in chronological order within its world', () => {
  const data = emptyWorkspace();
  const a = newRole('base', '甲'), b = newRole('base', '乙'), branch = newRole('branch', '甲');
  a.messages = [{ id:'shared', mine:true, text:'第二句', at:20, mode:'dialogue' }];
  b.messages = [{ id:'shared', mine:false, speaker:'群成员', text:'第一句', at:10, mode:'story' },
    { id:'gone', mine:false, revoked:true, text:'撤回内容', at:9, mode:'dialogue' }];
  branch.messages = [{ ...a.messages[0]!, text:'其他世界线' }];
  data.conversations = [a,b,branch];
  const chapter = {id:'chapter', world:'base', title:'周末', note:'随记', refs:[a.id+'/shared',b.id+'/shared',b.id+'/gone'], updated:30};
  data.chapters = [chapter];
  const restored = readDesktopBackup(JSON.parse(JSON.stringify(data)));
  assert.deepEqual(restored.chapters, [chapter]);
  const lines = chapterLines(restored);
  assert.deepEqual(lines.map(x => x.author), ['群成员','我']);
  const text = chapterMarkdown(chapter, '本', lines);
  assert.ok(text.indexOf('第一句') < text.indexOf('第二句'));
  assert.match(text,/1 条原文已不可用/); assert.doesNotMatch(text,/撤回内容|其他世界线/);
  restored.conversations[0]!.messages[0]!.revoked = true;
  assert.doesNotMatch(chapterMarkdown(chapter,'本',chapterLines(restored)),/第二句/);
  assert.throws(() => readDesktopBackup({...data, chapters:[{...chapter, refs:[{}]}]}));
});

test('linked story sends each recent story line once while preserving phone, speaker and clock',()=>{
  const work=emptyWorkspace(),role=newRole('base','读者');
  work.carryStoryContext=true;
  role.messages=[{id:'a',mode:'story',at:1000,mine:false,text:'风吹开窗。'},{id:'b',mode:'dialogue',at:2000,mine:true,text:'书到了。'}];
  const data=JSON.stringify(messagePrompt(work,role,'story'));
  assert.equal(data.split('风吹开窗。').length,2);
  assert.match(data,/书到了。/);
  assert.match(data,/1970-01-01T00:00:01.000Z/);
});

test('automatic memory is grounded in a live source, recalled by the preview, and obeys opt-out',()=>{
  const w=emptyWorkspace(),room=newRole('base','向导');w.conversations.push(room);
  const msg={id:'evidence',mode:'dialogue' as const,mine:true,at:5,text:'我每周三去图书馆值班。'};
  room.messages.push(msg);
  room.reviews=readSuggestions(JSON.stringify({items:[{kind:'memory',subject:room.id,topic:'固定活动',value:'推测的信息',source:msg.id,quote:msg.text}]}),w,room,'dialogue',[msg]);
  assert.equal(saveGroundedReviews(w,room,[...room.reviews]),1);
  let selected='';const prompt=messagePrompt(w,room,'dialogue',msg.id,false,undefined,false,m=>{selected=m;});
  assert.equal(selected,msg.text);assert.ok(prompt[0]!.content.includes(selected));
  assert.equal(room.reviews.length,0);assert.equal(roleMemories(room).length,1);
  room.messages[0]!.revoked=true;messagePrompt(w,room,'dialogue',undefined,false,undefined,false,m=>{selected=m;});assert.equal(selected,'');
  w.reviewSettings={facts:true,mode:true,autoMemory:false};
  const next={...msg,revoked:false,id:'next',text:'记住：下次带书签。'};room.messages.push(next);learnPlayedMemory(w,room,next);assert.equal(roleMemories(room).length,1);
  w.reviewSettings.autoMemory=true;learnPlayedMemory(w,room,next);learnPlayedMemory(w,room,next);assert.equal(roleMemories(room).length,2);
});

test('played choices and witnessed events survive same-place ambient dedup and keep both sources',()=>{
  const w=emptyWorkspace(),room=newRole('base','向导');w.conversations.push(room);
  const f:StageFrame={v:1,linear:true,place:'书店',backdrop:'cafe',speaker:room.name,mood:'calm',line:'书到了。',narration:'',choices:[],onStage:[room.name]};
  const play=(id:string,line:string,rest:Partial<StageFrame>={},replyTo='')=>{
    const stage={...f,line,...rest};
    const msg={id,text:stage.narration+line,at:100,mode:'story' as const,mine:false,syncDetails:{speakerId:room.id},stage,replyTo};
    room.messages.push(msg);learnPlayedMemory(w,room,msg);return msg;
  };
  play('visit','书到了。');play('ambient','请坐吧。');
  room.messages.push({id:'answer',mode:'story',mine:true,at:101,text:'把蓝色书签留给我。'});
  const response=play('react','我先给你收好。',{},'answer');
  const departure='向导把门关上后离开。';
  const last=play('leave','明天见。',{narration:departure,event:{kind:'departure',quote:departure,target:'',label:''}});
  learnPlayedMemory(w,room,last);
  const rows=roleMemories(room);assert.equal(rows.length,3);
  const item=rows.find(m=>m.id==='auto-react')!;assert.deepEqual(item.sourceIds,['answer','react']);
  assert.equal(memoryEvidenceCurrent(room,item),true);response.replyTo='visit';assert.equal(memoryEvidenceCurrent(room,item),false);
  const event=rows.find(m=>m.id==='auto-leave')!;assert.match(String(event.topic),/离场/);assert.ok(!String(event.text).includes('向导说'));
  assert.equal(memoryEvidenceCurrent(room,event),true);last.syncDetails.speakerId='other';assert.equal(memoryEvidenceCurrent(room,event),false);
});

test('the file assistant is opt-in per room, including older saved desktop preferences',()=>{
  const solo=newRole('base','同学'),group=newRole('base','小组','group');
  assert.equal(assistantEnabled(solo),false);
  group.desktopTaskRecognition=true;
  assert.equal(assistantEnabled(group),true);
  group.fileAssistantEnabled=false;
  assert.equal(assistantEnabled(group),false);
  assert.equal(assistantEnabled(undefined),false);
});

test('the lore master switch and explicit entry switches survive backup independently',()=>{
  const work=emptyWorkspace(),role=newRole('base','同学');
  role.loreEnabled=false;
  const entry={id:'book-entry',title:'集合地点',text:'在钟楼下集合',keys:'',enabled:true};
  role.lore=[entry,{...entry,id:'disabled',enabled:false,text:'隐藏条目'}];
  work.conversations.push(role);
  const roundtrip=readDesktopBackup(JSON.parse(JSON.stringify(work)));
  const room=roundtrip.conversations[0]!;
  const prompt=()=>JSON.stringify(messagePrompt(roundtrip,room,'dialogue'));
  assert.equal(room.lore?.[0]?.enabled,true);
  assert.ok(!prompt().includes(entry.text));
  room.loreEnabled=true;
  assert.ok(prompt().includes(entry.text));assert.ok(!prompt().includes('隐藏条目'));
});

test('old group relationship presentation is removed without changing evidence or chat originals',()=>{
  const work=emptyWorkspace(),room=newRole('base','小组','group');
  const original='【本会话虚构关系】用户向甲和乙提出求婚，该角色在聊天中明确答应。';
  room.messages.push({id:'source',text:original,at:1,mode:'dialogue',mine:true});
  setRoleMemories(room,[{id:'agreement',topic:'角色约定：甲',text:original,sourceIds:['source']}]);
  work.conversations.push(room);
  const restored=readDesktopBackup(JSON.parse(JSON.stringify(work))).conversations[0]!;
  assert.equal(roleMemories(restored)[0]?.text,original.slice('【本会话虚构关系】'.length));
  assert.equal(restored.messages[0]?.text,original);
  assert.deepEqual(roleMemories(restored)[0]?.sourceIds,['source']);
});
