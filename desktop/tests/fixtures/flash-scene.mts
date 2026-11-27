// Driven by the ignored native test. Use an in-memory world and the production playback code.
import {createInterface} from 'node:readline';
import {setTimeout as delay} from 'node:timers/promises';
import {stdin,stdout,argv} from 'node:process';
import {mockIPC,clearMocks} from '@tauri-apps/api/mocks';
import {emptyWorkspace,newRole} from '../../src/model.ts';
import {useWorkspace} from '../../src/useWorkspace.ts';
import type {StageAction} from '../../src/linearStage.ts';

Object.defineProperty(globalThis,'window',{configurable:true,value:{}});
const model=argv[2],world=emptyWorkspace();
const leader=newRole('base','阿罗娜'),partner=newRole('base','普拉娜');
leader.persona='遇到难题会先动手试一试，喜欢画示意图。';
partner.persona='细心，常用一句干脆的反问提醒同伴。';
leader.stageStyle='short';
world.conversations.push(leader,partner);
world.providers=[{id:'test',base:'http://localhost',model,intentModel:model,name:'固定场景',hasKey:true}];
world.defaultProvider='test';world.selectedConversation=leader.id;world.mode='story';
world.reviewSettings={facts:false,mode:false};
const vm=useWorkspace();vm.data.value=world;vm.ready.value=true;
const answers=new Map<number,(packet:unknown)=>void>();
const reader=createInterface({input:stdin});
reader.on('line',line=>{
  const {id,packet}=JSON.parse(line);
  answers.get(id)?.(packet);answers.delete(id);
});
reader.on('close',()=>{for(const resolve of answers.values())resolve({error:'试演传输已关闭'});answers.clear();});
let seq=0;
mockIPC((cmd,args)=>{
  if(cmd!=='generate_reply')return;
  const req=args as {shortStage:boolean;shortOptions?:boolean;stageLines?:number;messages:unknown[]};
  if(!req.shortStage)return '{"items":[]}';
  const id=++seq;
  return new Promise(resolve=>{
    answers.set(id,resolve);
    stdout.write(JSON.stringify({id,messages:req.messages,stageLines:req.stageLines,shortOptions:req.shortOptions})+'\n');
  });
});
const scene='两人在夏莱办公室准备归还一本借来的图册，发现夹着一张缺少署名的便签。让她们自己想办法找出主人，由老师在中途表态。';
const room=()=>vm.selected.value!;
const play=(action:StageAction,speech='',direction='')=>vm.performStage(speech,direction,room().stageRoute?.anchor??'','short',action);
const batches:{lines:number;choiceAt:number[];narrated:number}[]=[],crossMs:number[]=[];
try{
  const start=performance.now();
  await play('quickStart','',scene);
  const openingMs=Math.round(performance.now()-start);
  await play('prefetch');
  for(let batch=0;batch<3;batch++){
    const info={lines:0,choiceAt:[] as number[],narrated:0};batches.push(info);
    while(true){
      const route=room().stageRoute!,frame=room().messages.at(-1)!.stage!;
      info.lines++;if(frame.narration)info.narrated++;
      if(!route.remaining.length)break;
      if(batch===0 && route.remaining.length*2<=route.total)await play('prefetch');
      await delay(700);
      if(frame.choices.length){info.choiceAt.push(info.lines);await play('choice',frame.choices[batch%2]!);}
      else await play('next');
    }
    if(batch<2){
      const started=performance.now();await play('next');crossMs.push(Math.round(performance.now()-started));
    }
  }
  stdout.write(JSON.stringify({report:{model,openingMs,crossMs,readingMsPerLine:700,batches,
    samples:vm.stageSamples.value.map(({world,owner,...s})=>s).reverse()}})+'\n');
}finally{reader.close();stdin.unref?.();clearMocks();}
