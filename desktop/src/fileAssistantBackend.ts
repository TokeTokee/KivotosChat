import {deliveryFormat,readingQuestion,type DeliveryKind} from './fileDelivery';
import { Channel, invoke } from '@tauri-apps/api/core';
import { assistantEnabled,type Workspace } from './model';
import { generateConversationReply,serviceConfig } from './remoteBackend';

export async function fileAssistantAnswer(work:Workspace,roomId:string|undefined,messages:{role:string;content:string}[],job=crypto.randomUUID() as string,onProgress?:(chars:number)=>void){
  const room=work.conversations.find(r=>r.id===roomId);
  if(roomId&&!assistantEnabled(room))throw Error('请先在本会话设置中开启文件助手。');
  const backend=room?.fileBackend??work.defaultFileBackend??'wifi';
  const ordinary=work.providers.filter(p=>p.model!=='openclaw/main');
  const model=ordinary.find(p=>p.id===room?.provider)??ordinary.find(p=>p.id===work.defaultProvider)??ordinary[0];
  const request={id:model?.id??'',base:model?.base??'',model:model?.model??'',job,messages};
  async function runOrdinary(){
    if(!model)throw Error('请先配置用于文件问答的模型。');
    if(onProgress){
      let streamed='';
      const onChunk=new Channel<string>(piece=>{streamed+=piece;onProgress(streamed.length);});
      const reply=await invoke<string>('generate_reply',{...request,onChunk});
      return (typeof reply==='string'&&reply.trim()?reply:streamed);
    }
    return invoke<string>('generate_reply',request);
  }
  if(backend==='wifi')return runOrdinary();
  if(backend==='wifi-openclaw'||backend==='wifi-hermes'){
    const kind=backend==='wifi-openclaw'?'openclaw':'hermes';
    try{
      const reply=await invoke<string|null>('local_assistant_reply',{kind,messages,room:roomId??null});
      if(reply!==null)return reply;
      throw Error(`尚未启用 Wi-Fi 版 ${kind==='hermes'?'Hermes':'OpenClaw'}，请在「助手与后端 → 高级 Wi-Fi 助手」中点击请求连接。`);
    }catch(e){
      if(work.assistantAutoFallback && model)return runOrdinary();
      throw e;
    }
  }
  const service=await serviceConfig();
  if((service?.tier??1)>=2){
    const reply=await invoke<string|null>('local_assistant_reply',{kind:backend,messages,room:roomId??null});
    if(reply!==null)return reply;
  }
  if(service?.tier!==3){
    if(work.assistantAutoFallback && model)return runOrdinary();
    throw Error(`当前选择了 ${backend==='hermes'?'Hermes（服务器）':'OpenClaw（服务器）'}，请在 Pro 档配置服务器转发，或改选「高级 Wi-Fi 助手」同 Wi-Fi 直连。`);
  }
  const gateway=work.providers.find(p=>p.id===room?.remoteBackend?.provider&&p.model==='openclaw/main')??work.providers.find(p=>p.model==='openclaw/main'&&p.hasKey);
  const identity={id:'files-'+(room?.id??'library'),remoteBackend:{kind:backend,provider:gateway?.id}};
  try{
    return await generateConversationReply(work,identity,request);
  }catch(e){
    if(work.assistantAutoFallback && model)return runOrdinary();
    throw e;
  }
}

export async function attachmentIntent(work:Workspace,roomId:string|undefined,text:string,names:string[]):Promise<DeliveryKind|undefined>{
  const local=deliveryFormat(text);
  const room=work.conversations.find(r=>r.id===roomId);
  if(local||!room?.desktopTaskRecognition||!assistantEnabled(room)||readingQuestion(text)||!text.trim())return local;
  const models=work.providers.filter(p=>p.model!=='openclaw/main');
  const p=models.find(p=>p.id===room.provider)??models.find(p=>p.id===work.defaultProvider)??models[0];
  if(!p?.intentModel?.trim())return;
  const raw=await invoke<string>('generate_reply',{id:p.id,base:p.base,model:p.intentModel.trim(),job:crypto.randomUUID(),messages:[
    {role:'system',content:'判断当前要求是否要用提供的附件实际制作新文件。只返回 docx、xlsx、pptx、csv、txt、md、html、json 或 chat。介绍、问答、讨论格式、教程、否定制作都选 chat。'},
    {role:'user',content:JSON.stringify({附件:names,要求:text.slice(0,3000)})}]});
  const type=raw.trim().toLowerCase();
  return ['docx','xlsx','pptx','csv','txt','md','html','json'].includes(type)?type as DeliveryKind:undefined;
}
