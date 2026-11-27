import assert from 'node:assert/strict';
import {test} from 'node:test';
import {emptyWorkspace,newRole,messagePrompt,type Message} from '../src/model.ts';
import {stageAppearances} from '../src/stageAppearances.ts';
import type {StageFrame} from '../src/storyStage.ts';

test('a guest recognises their own played promise in a later private message in the same world',()=>{
  const work=emptyWorkspace(),guest=newRole('base','新名字'),room=newRole('base','向导');
  const frame:StageFrame={v:1,place:'书店',backdrop:'library',speaker:'旧名字',mood:'calm',narration:'',line:'蓝色书签留在柜台。',choices:[],onStage:['向导','旧名字'],linear:true};
  const answer:Message={id:'answer',text:'书签放哪？',mine:true,mode:'story',at:2};
  const msg:Message={id:'quote',text:frame.line,mine:false,mode:'story',at:3,replyTo:answer.id,stage:frame,syncDetails:{speakerId:guest.id}};
  room.messages=[answer,msg,{...msg,id:'off',stage:{...frame,onStage:['向导']}},{...msg,id:'failed',failed:true},
    {...msg,id:'other',syncDetails:{speakerId:room.id}}];
  work.conversations.push(room,guest,{...room,id:'elsewhere',world:'another'});
  guest.messages.push({id:'phone',mode:'dialogue',text:'蓝色书签在哪里？',mine:true,at:8});
  assert.deepEqual(stageAppearances(work.conversations,guest).map(r=>[r.message.id,r.answer]),[['quote',answer.text]]);
  const legacyFrame={...frame,speaker:guest.name,onStage:[guest.name]};
  const archive={...room,messages:[{...msg,stage:legacyFrame,syncDetails:undefined,speaker:guest.name}]};
  assert.equal(stageAppearances([guest,archive],guest).length,1);
  assert.equal(stageAppearances([guest,archive,{...guest,id:'namesake'}],guest).length,0);
  const recall=()=>{let found='';messagePrompt(work,guest,'dialogue','phone',false,[],false,m=>{found=m;});return found;};
  assert.ok(recall().includes(frame.line));assert.ok(recall().includes(answer.text));
  work.reviewSettings={mode:true,facts:true,autoMemory:false};assert.equal(recall(),'');
  work.reviewSettings.autoMemory=true;msg.revoked=true;assert.equal(recall(),'');
  msg.revoked=false;msg.text='已编辑原文';assert.equal(recall(),'');
});
