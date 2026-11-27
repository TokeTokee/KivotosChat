<script setup lang="ts">
import {commonPrefs,trackPrefChanges} from './contextSync';
import {roleRecordCard} from './roleRecord';
import RoleRecords from './RoleRecords.vue';
import RawInspector from "./RawInspector.vue";
import {eraseFloors,messagePrompt,temporaryConversation} from "./model";
import NativeScriptSlots from "./NativeScriptSlots.vue";
import {shallowReactive} from "vue";
import {withChatRequest,chatPreview} from "./chatRequest";
import {compareChatOrder,newChatTurn} from "./chatOrder";
import {assistantActor,assistantActors,refersToMaterials} from "./fileDelivery";
import {Cpu,Clapperboard,FolderOpen} from '@lucide/vue';
import ActorPicker from "./ActorPicker.vue";
import {chatPublished,syncLanConnected,syncRelayConnected} from './syncChatGate';
import StoryPlanEditor from './StoryPlanEditor.vue';
import {canMarkPlan,savePlanMark,type PlanMark} from './storyPlans';
import { version as appVersion } from '../package.json';
import {blockHistoricalSources} from './historyMemory';
import HistoryRebuildPanel from './HistoryRebuildPanel.vue';
import RoleContextInspector from './RoleContextInspector.vue';
import {activeMention,memberPage} from './memberPicker';
import DeviceFileCard from './DeviceFileCard.vue';
import type {DeviceFile} from './deviceSync';
import DeviceSyncSettings from './DeviceSyncSettings.vue';
import CompanionSettings from './CompanionSettings.vue';
import { useCompanion } from './useCompanion';
import { randomBetween } from './companion';
import { invoke } from '@tauri-apps/api/core';
import { nextTick, onBeforeUnmount, onMounted, reactive, ref, computed, watch } from 'vue';
import { ArrowDown, ArrowDownToLine, BellOff, BookOpen, Check, ChevronDown, ChevronLeft, ChevronRight,
  CircleAlert, Cloud, Copy, Ellipsis, FileText, FileUp, GitBranch, Heart, MessageCircle, MessagesSquare, Moon,
  Pencil, Pin, Plus, Reply, Search, Send, Settings2, ShieldCheck, SkipForward, Sparkles, Star, Sun, Trash2, Users, Wifi, X } from '@lucide/vue';
import Avatar from './Avatar.vue';
import StoryStage from './StoryStage.vue';
import type {StageReading} from './stageReading';
import ChatPhoto from './ChatPhoto.vue';
import {storePhoto} from './chatImages';
import StickerDraft from './StickerDraft.vue';
import ChatMedia from './ChatMedia.vue';
import ActivityJournal from './ActivityJournal.vue';
import ChapterNotebook from './ChapterNotebook.vue';
import WorldBook from './WorldBook.vue';
import {localTask,parseTaskIntent,type TaskFormat} from './taskIntent';
import {applyCard,invalidCard,finalizedCards,type CardPage} from './cardBatch';
import GroupTurns from './GroupTurns.vue';
import MentionInbox from './MentionInbox.vue';
import { sourceMessage, type GroupSource } from './groupConversations';
import ReferenceLibrary from './ReferenceLibrary.vue';
import { offlineRole, generateConversationReply, usesRemote } from './remoteBackend';
import { applySuggestion, evidenceKey, recalledMemories, type Review } from './conversationReview';
import { forkAtMessage, forkAtSceneEvent, forkForThisDesktop } from './model';
import LocalFiles from './LocalFiles.vue';
import LocalReplyReview from './LocalReplyReview.vue';
import RequestPlugins from './RequestPlugins.vue';
const pluginSection=ref<'scripts'|'requests'>('scripts');
import ChatExtensionSettings from './ChatExtensionSettings.vue';
import {granted as scriptGrant} from './chatRequest';
import ChatExtensionFrame from './ChatExtensionFrame.vue';
import {consoleButton,changesScriptTree,addons,save as saveAddons,hasMessageView,messageViewScript,installedFloor} from './chatExtensions';
const floorHtml=(source:string)=>/^\s*\x60{3}html?\s*\n([\s\S]*?)^\s*\x60{3}/im.exec(source)?.[1]??source;
import RichFloor from "./RichFloor.vue";
import {shownFrames,shownText,displayedActions,withinDisplayRange} from "./scriptDisplay";
import {contactRecord,scriptCharacter,scriptHistory} from './scriptCharacters';
import {editScriptBook,editScriptMessages,scriptBook} from './chatScriptRecords';
import AssistantCenter from './AssistantCenter.vue';
import RemoteBackendControls from './RemoteBackendControls.vue';
import StagePackImport from './StagePackImport.vue';
import RolePackImport from './RolePackImport.vue';
import {rolePackId,type RoleEntry} from './rolePacks';

import RoleMemoryReader from './RoleMemoryReader.vue';
import { roleWorldbookMatches, assistantEnabled, affinityLevel, findMessages, latest, makeId, modeLabel, roleMemories, setRoleMemories, snapshot, toneFor, validScore, type HistoryFilter, type Message, type Mode, type Page, type Provider, type Role, type RoleMemory } from './model';
import { useWorkspace } from './useWorkspace';
import { roleCast, sceneConflict, strictWorld, type SceneConflict } from './strictStory';

const {
  threadVisible, readingHint, performStage, stageBufferInfo, stageSamples,
  data, ready, fatal, saveError, toast, generating, replyTo, lastError, world, mode, roles, rooms, selected,
  historyRunning, historySource, historyRange, historyFlash, historyProgress, rebuildHistory, stopHistoryRebuild, resumeHistory,
  messages, memoryStatus, promptSnapshots, streamKey, draft, notify, persist, initialize, markRead, unread, selectConversation, selectMode, reviewing, reviewTurn,
  selectWorld, addWorld, providerFor, applySyncedWorkspace, interrupted, generate, send, postAttachment, revoke, deleteRole, makePost, pickAndroidBackup,
  saveBackup, restoreBackup, roleName, roleAvatar, createDemo, newRole, changeStrict, commitScene,
} = useWorkspace();
const { status: companionStatus } = useCompanion(data, ready, saveError, generating, providerFor, persist);

import {deliveryFormat,readingQuestion,type DeliveryKind} from './fileDelivery';
import OfficeExportDialog from './OfficeExportDialog.vue';
const officeExport=ref<{title:string;text:string;kind?:TaskFormat}>();
type FileTaskChoice={key:string;role:string;world:string;lane:Mode;text:string;format:TaskFormat|DeliveryKind;message:string;file?:import('./deviceSync').DeviceFile;at:number;actorName?:string;actorId?:string;working?:boolean;started?:boolean;issue?:string;editing?:boolean;progress?:string;completed?:{id:string;name:string;room?:string;workspaceFile?:string;openedPath?:string}};
type RecognitionTask={key:string;job:string;message:string;seq:number;at:number;actorName?:string;actorId?:string};
const taskChoices=reactive<Record<string,FileTaskChoice>>({});
const recognitions=reactive<Record<string,RecognitionTask>>({});
const batchSeed=ref('');
const taskChoice=computed(()=>taskChoices[streamKey.value]);
const recognition=computed(()=>recognitions[streamKey.value]);
let routing=0;
function cancelRecognition(asChat=false,targetKey=streamKey.value){
  const pending=recognitions[targetKey];
  if(pending){
    routing++;
    delete recognitions[targetKey];
    void invoke('cancel_reply',{job:pending.job}).catch(e=>notify(String(e)));
    if(asChat){
      const [roomId,lane]=targetKey.split(':') as [string,Mode];
      const room=data.value.conversations.find(r=>r.id===roomId);
      if(room)void generate(room,lane,{through:pending.message});
    }
  }
  const active=taskChoices[targetKey];
  if(active && !active.working)delete taskChoices[targetKey];
}
const mixedComposer=ref<InstanceType<typeof StickerDraft>>();
const stickerDraft=computed(()=>data.value.photoDrafts?.[streamKey.value]?.sticker ? data.value.photoDrafts[streamKey.value] : undefined);
function attachPhoto(value?:import('./chatImages').ChatPhoto) {
  const photos=data.value.photoDrafts??={};
  if(value?.sticker){
    const start=composer.value?.selectionStart ?? stickerDraft.value?.offset ?? draft.value.length;
    const end=composer.value?.selectionEnd ?? start;
    if(end>start)draft.value=draft.value.slice(0,start)+draft.value.slice(end);
    photos[streamKey.value]={...value,offset:start};
    void nextTick(()=>mixedComposer.value?.placeAfter());
  }else if(value)photos[streamKey.value]=value;else delete photos[streamKey.value];
  void persist();
}
function editSticker(text:string,offset:number){
  if(!stickerDraft.value)return;
  stickerDraft.value.offset=offset;draft.value=text;
}
function removeSticker(text:string,caret:number){
  draft.value=text;attachPhoto();void nextTick(()=>{composer.value?.focus();composer.value?.setSelectionRange(caret,caret);});
}
function isStickerRow(row:Message){
  if(!row.photoKey)return false;
  return row.syncDetails?.inlineSticker===true||row.text.trim()==='[表情]'||(data.value.stickers??[]).includes(row.photoKey)||!row.mine;
}
function collectSticker(id:string){
  const list=data.value.stickers??[];
  if(list.includes(id)){notify('该表情已在表情库中');return;}
  if(list.length>=100){notify('表情库最多 100 张，请先清理后再收藏');return;}
  data.value.stickers=[id,...list];
  void persist();
  notify('已收藏到表情库');
}
function insertEmoji(emoji:string) {
  if(mixedComposer.value){mixedComposer.value.insertText(emoji);return;}
  const input=composer.value;
  const start=input?.selectionStart??draft.value.length, end=input?.selectionEnd??start;
  if(draft.value.length-end+start+emoji.length>8000)return;
  draft.value=draft.value.slice(0,start)+emoji+draft.value.slice(end);
  void nextTick(()=>{input?.focus();input?.setSelectionRange(start+emoji.length,start+emoji.length);});
}
const taskFormatOptions:readonly {id:DeliveryKind;label:string}[]=[
  {id:'docx',label:'Word'},{id:'xlsx',label:'Excel'},{id:'pptx',label:'PowerPoint'},
  {id:'md',label:'Markdown'},{id:'txt',label:'TXT'},{id:'csv',label:'CSV'},
  {id:'html',label:'HTML'},{id:'json',label:'JSON'},
];
async function speakTaskActors(roomRef:{id:string;world:string},lane:Mode,actors:ReturnType<typeof assistantActors>,phase:'start'|'done'|'fail',detail:{text:string;format:string;file?:string;excerpt?:string;error?:string;replyTo:string}){
  if(!actors.length)return;
  const initialRoom=data.value.conversations.find(r=>r.id===roomRef.id&&r.world===roomRef.world);
  if(!initialRoom)return;
  if(phase==='start'&&initialRoom.messages.some(m=>m.replyTo===detail.replyTo&&m.syncDetails?.detail==='file-result:start'))return;
  const p=providerFor(initialRoom)??data.value.providers.find(x=>x.id===data.value.defaultProvider&&x.model!=='openclaw/main')??data.value.providers.find(x=>x.model!=='openclaw/main');
  const quickModel=p?.intentModel?.trim()||p?.model||'';
  const priorLines:string[]=[];
  const pendingMsgs:Message[]=[];
  for(let i=0;i<actors.length;i++){
    const actor=actors[i]!;
    const partner=actors.length>1?actors[1-i]:undefined;
    const fallback=phase==='start'
      ?(i===0?`收到，马上开始为你制作 ${detail.format.toUpperCase()} 文件。`:`我也一起帮忙核对，稍等一下。`)
      :phase==='done'
        ?(i===0?`「${detail.file??'文档'}」已生成并存好，点卡片就能直接打开。`:`我也复核过了，格式和内容都没问题。`)
        :(i===0?`抱歉，这次生成失败了（${(detail.error??'未知错误').slice(0,40)}），点重试即可。`:`错误原因已保留，调整后再试一次吧。`);
    let reply=fallback;
    if(p && quickModel){
      const stageDesc=phase==='start'
        ?`用户刚确认开始一项文件制作任务（要求：${detail.text.slice(0,220)}，格式：${detail.format.toUpperCase()}）。请用你自己的角色语气，严格只说 1 句简短的话表示任务开始了。`
        :phase==='done'
          ?`文件制作任务已完成，文件名「${detail.file??'文档'}」已保存到电脑共享文件夹。请用你自己的角色语气，严格只说 1 句简短的话汇报完成。`
          :`文件制作任务失败（${(detail.error??'').slice(0,120)}）。请用你自己的角色语气，严格只说 1 句简短的话说明失败并提示重试。`;
      const partnerHint=partner?`你正在群聊中和「${partner.name}」配合担任文件助手。${priorLines.length?`刚才 ${actors[0]!.name} 说了「${priorLines[0]}」，请简短接一句即可。`:'请先简短开口。'}`:'';
      try{
        const out=await invoke<string>('generate_reply',{
          id:p.id,base:p.base,model:quickModel,job:makeId(),
          messages:[
            {role:'system',content:`你是「${actor.name}」。角色设定：${(actor.persona??'').slice(0,900)}。${partnerHint}严格只输出 1 句角色台词，不要换行、不要加引号或舞台动作，控制在 35 字以内。`},
            {role:'user',content:stageDesc}
          ]
        });
        if(typeof out==='string'&&out.trim()){
          const firstLine=out.trim().split(/\r?\n/)[0]?.trim()||out.trim();
          reply=firstLine.slice(0,120);
        }
      }catch{}
    }
    priorLines.push(reply);
    pendingMsgs.push({
      id:makeId(),mode:lane,mine:false,text:reply,at:Date.now()+i,
      speaker:actor.name,replyTo:detail.replyTo,
      syncDetails:{speakerId:actor.id,detail:`file-result:${phase}`}
    });
  }
  const freshRoom=data.value.conversations.find(r=>r.id===roomRef.id&&r.world===roomRef.world);
  if(!freshRoom)return;
  if(phase==='start'&&freshRoom.messages.some(m=>m.replyTo===detail.replyTo&&m.syncDetails?.detail==='file-result:start'))return;
  for(const msg of pendingMsgs){
    msg.turn=newChatTurn(msg.id,freshRoom.messages);
    freshRoom.messages.push(msg);
  }
  await persist();
  if(!saveError.value)chatPublished.value++;
  if(streamKey.value===`${freshRoom.id}:${lane}`)void nextTick(()=>scrollDown());
}
async function openTaskOutput(completed:{id:string;name:string;room?:string;workspaceFile?:string;openedPath?:string},folder=false){
  try{
    if(!deviceFiles.value)throw Error('文件助手尚未就绪。');
    if(folder){await deviceFiles.value.openFolder(completed.room);return;}
    const opened=await deviceFiles.value.openFile(completed);
    completed.openedPath=opened;
    notify('已打开文件：'+completed.name);
  }catch(e){notify('打开失败：'+String(e));}
}
async function copyTaskPath(completed:{openedPath?:string;workspaceFile?:string;name:string}){
  try{await navigator.clipboard.writeText(completed.openedPath||completed.workspaceFile||completed.name);notify('已复制文件位置');}
  catch{notify('复制失败，请手动查看文件夹');}
}
async function confirmFileTask(asChat=false,targetKey=streamKey.value){
  const t=taskChoices[targetKey];
  const room=data.value.conversations.find(r=>r.id===t?.role && r.world===t?.world);
  if(!t||!room||t.working)return;
  if(asChat||!assistantEnabled(room)){delete taskChoices[targetKey];void generate(room,t.lane,{through:t.message});return;}
  if(t.format==='workshop'){batchSeed.value=t.text;delete taskChoices[targetKey];navigate('files');return;}
  t.working=true;t.issue='';t.editing=false;t.completed=undefined;t.progress='正在安排角色开工并撰写文档…';
  const roomRef={id:room.id,world:room.world};
  const actors=assistantActors(data.value,room,t.text);
  const needStart=!t.started;
  t.started=true;
  const greeting=needStart
    ?speakTaskActors(roomRef,t.lane,actors,'start',{text:t.text,format:t.format,replyTo:t.message})
    :Promise.resolve();
  try{
    if(!deviceFiles.value)throw Error('文件助手尚未就绪。');
    let savedName='';
    let excerpt='';
    let completedCard:{id:string;name:string;room?:string;workspaceFile?:string}|undefined;
    if(t.file){
      const out=await deviceFiles.value.processRecent(t.file,t.text,t.message,t.format,false);
      savedName=out?.workspaceFile||out?.name||t.file.name;
      completedCard={id:out?.id||t.file.id,name:out?.name||t.file.name,room:out?.room||room.id,workspaceFile:out?.workspaceFile};
      notify('已整理完成并保存到电脑共享文件夹。');
    }else{
      const result=await deviceFiles.value.createDocument(room,t.lane,t.text,t.message,t.format,chars=>{
        if(taskChoices[targetKey]===t)t.progress=`正在生成文档正文…（已收到 ${chars} 字）`;
      },false);
      savedName=result.card.workspaceFile||result.card.name;
      excerpt=result.excerpt;
      completedCard={id:result.card.id,name:result.card.name,room:result.card.room||room.id,workspaceFile:result.card.workspaceFile};
      notify(`已生成「${result.card.name}」并保存到电脑共享文件夹。`);
    }
    await greeting;
    if(taskChoices[targetKey]===t){t.completed=completedCard;t.progress='';}
    await speakTaskActors(roomRef,t.lane,actors,'done',{text:t.text,format:t.format,file:savedName,excerpt,replyTo:t.message});
    if(streamKey.value===targetKey)void nextTick(()=>scrollDown());
  }catch(e){
    const msg=String(e);
    await greeting;
    if(taskChoices[targetKey]===t){t.issue=msg;t.progress='';}
    notify('文档生成失败：'+msg);
    await speakTaskActors(roomRef,t.lane,actors,'fail',{text:t.text,format:t.format,error:msg,replyTo:t.message});
  }finally{t.working=false;}
}
const page = ref<Page>('messages');
const transferOpen=ref(false);
async function saveStageReading(value:StageReading){
  const previous=data.value.stageReading;
  data.value.stageReading=value;
  await persist();
  if(saveError.value){data.value.stageReading=previous;throw Error(saveError.value);}
}
const stageRoom=ref('');
const stageCastOpen=ref(false);
const stageCast=computed(()=>roles.value.filter(r=>r.kind==='role'&&!r.freeWorld&&(selected.value?.freeWorld||selected.value?.members.includes(r.id))));
watch([page,streamKey],()=>{stageRoom.value='';stageCastOpen.value=false;});
async function enterStage(actor?:Role):Promise<void>{
  const room=actor??selected.value;if(!room)return;
  if(room.kind!=='role'||room.freeWorld){
    if(stageCast.value.length===1)return enterStage(stageCast.value[0]);
    stageCastOpen.value=!stageCastOpen.value;return;
  }
  selectConversation(room,'story');await nextTick();
  if(page.value==='messages'&&selected.value?.id===room.id)stageRoom.value=room.id;
}
const groupTurns=ref<InstanceType<typeof GroupTurns>>();
const privateSource=ref<{room:string;id:string}>();
const attachOrigin=computed(()=>data.value.privateDrafts?.[streamKey.value]);
function startPrivate(room:Role,message:Message){
  privateSource.value={room:room.id,id:message.id};messageMenu.value='';openDialog('groupPrivate');
}
function continuePrivately(person:Role) {
  const source=privateSource.value;
  if(!source)return;
  const ref={group:source.room,message:source.id,target:person.id};
  if(!sourceMessage(data.value,person,ref)){dialogError.value='群消息或成员已改变。';return;}
  (data.value.privateDrafts??={})[person.id+':dialogue']=ref;
  closeDialog();selectConversation(person,'dialogue');void nextTick(()=>composer.value?.focus());
}
function showGroupSource(room:Role,ref:GroupSource|undefined){
  const origin=sourceMessage(data.value,room,ref);
  if(origin)void openOriginal(origin.group,origin.message);else notify('这条群消息已不可用。');
}
function clearOrigin(){
  if(data.value.privateDrafts)delete data.value.privateDrafts[streamKey.value];
  void persist();
}
function markMentions(keys:string[]){data.value.readMentions=[...new Set([...(data.value.readMentions??[]),...keys])];void persist();}
function cancelGroupJob(job:string){
  const hit=Object.entries(generating.value).find(([,id])=>id===job);
  if(!hit)return;
  const [id,lane]=hit[0].split(':');
  const room=data.value.conversations.find(r=>r.id===id);
  if(room && (lane==='story'||lane==='dialogue'))interrupted(room,lane);
}
const search = ref('');
const searchMessages = ref('');
const favoriteOnly = ref(false);
const historyFilter = ref<HistoryFilter>({ query: '', lane: 'all', sender: 'all', favorites: false, proactive: false });
const historyLimit = ref(40);
const historyBox = ref<HTMLInputElement>();
const historyMatches = computed(() => page.value === 'history' ? findMessages(data.value, historyFilter.value) : []);
watch([historyFilter, () => world.value.id], () => { historyLimit.value = 40; }, { deep: true });
let requestedMessage = '';
const highlighted = ref('');
let highlightTimer: ReturnType<typeof setTimeout> | undefined;
const inspectorOwner=ref('');
const settings = ref<'model' | 'appearance' | 'data' | 'memory' | 'rebuild' | 'assistant' | 'records' | 'lore' | 'plugins'>('model');
const settingsQuery=ref('');
const adapterPage=ref<'hermes'|'openclaw'>('hermes');
const settingsIndex=[
  ['插件助手','插件助手','plugins','接入说明 安装 导入 思考 原生 插件 卸载'],
  ['连接 Wi-Fi 版 Hermes','高级 Wi-Fi 助手设置','assistant','检测 安装 网关 端口 教程 局域网 免服务器'],
  ['连接 Wi-Fi 版 OpenClaw','高级 Wi-Fi 助手设置','assistant','检测 安装 网关 端口 教程 局域网 免服务器'],
  ['助手与后端中心','助手与后端中心','assistant','Wi-Fi OpenClaw Hermes 服务器 测试连接 请求连接 后端'],
  ['查看角色记忆与上下文','角色记忆与上下文','memory','选择角色 提示词 召回 模型请求 分页 历史'],
  ['AI 重新整理角色记忆','AI 重新整理角色记忆','rebuild','旧聊天 空记忆 补记 回填 批量'],
  ['模型与 API','聊天模型','model','接口 密钥 模型地址'],['主动联系','主动联系','appearance','在线 离线 额度 托管 后台 动态'],
  ['外观','外观','appearance','主题 深色 浅色'],['剧情承接','剧情承接','appearance','跨模式 推进剧情 时间'],
  ['会话分析','会话分析','appearance','关系 记忆 模式建议 场景'],['通知','通知','appearance','后台消息 提醒'],
  ['我的资料','我的资料','appearance','昵称 头像'],['设备同步','设备同步','data','档位 Base Plus Pro Wi-Fi 蓝牙 文件传输'],
  ['Wi-Fi 文件助手设置','Wi-Fi 文件助手设置','assistant','局域网 共享文件 阅读 摘录 助手权限'],
  ['本会话的文件助手','会话文件助手','assistant','默认后端 Wi-Fi OpenClaw Hermes 开关'],
  ['角色与群聊世界书','角色世界书','lore','条目 总开关'],
  ['API 原始请求与回复','API 原始请求与回复','records','RAW JSON 请求 响应 调试'],['消息记录','消息记录','records','聊天 搜索 原文'],['活动记录','活动记录','records','操作 日志'],
  ['备份与恢复','本地工作区','data','导入 导出 恢复 Android 交换包'],
] as const;
const settingsHits=computed(()=>settingsIndex.filter(row=>settingsQuery.value.trim().toLowerCase().split(/\s+/).every(t=>row.join(' ').toLowerCase().includes(t))));
async function jumpSetting(row:typeof settingsIndex[number]){
  if(row[0]==='连接 Wi-Fi 版 Hermes')adapterPage.value='hermes';
  if(row[0]==='连接 Wi-Fi 版 OpenClaw')adapterPage.value='openclaw';
  settings.value=row[2];settingsQuery.value='';await nextTick();
  const el=Array.from(document.querySelectorAll<HTMLElement>('.section-wrap h3,.section-wrap summary,.section-wrap .detail-row')).find(e=>e.textContent?.includes(row[1]));
  el?.scrollIntoView({block:'center'});
}
const worldMenu = ref(false);
const dialog = ref<HTMLDialogElement>();
const modal = ref('');
const dialogError = ref('');
const loadingModels = ref(false);
const models = ref<string[]>([]);
const busy = ref(false);
const backupBusy = ref(false);
const draftingScene = ref(false);
const draftingPost = ref(false);
let postForm = 0;
const roomMenu = ref('');
const messageMenu = ref('');
const list = ref<HTMLElement>();
const bottom = ref<HTMLElement>();
const composer = ref<HTMLTextAreaElement>();
const mentionPeople = computed(() => {
  const group = selected.value;
  if (group?.kind !== 'group') return [];
  return group.members.map(id => roles.value.find(person => person.id === id)
    ?? { id, name: group.actorCards?.[id]?.name || roleName(id), avatar: roleAvatar(id) });
});
const caret=ref({start:0,end:0}),composerFocused=ref(false),dismissedToken=ref(''),mentionIndex=ref(0);
const mentionToken=computed(()=>activeMention(draft.value,caret.value.start,caret.value.end));
const tokenKey=computed(()=>mentionToken.value ? streamKey.value+'/'+mentionToken.value.start+'/'+mentionToken.value.query : '');
const suggestions=computed(()=>!composerFocused.value || !tokenKey.value || tokenKey.value===dismissedToken.value?[]:
  mentionPeople.value.filter(p=>p.name.toLocaleLowerCase().includes(mentionToken.value!.query.toLocaleLowerCase())));
watch(tokenKey,()=>{mentionIndex.value=0;dismissedToken.value='';});
watch(streamKey,()=>{composerFocused.value=false;caret.value={start:0,end:0};});
function trackCaret(){
  const field=composer.value;
  if(field)caret.value={start:field.selectionStart,end:field.selectionEnd};
}
function insertMember(person:{name:string}){
  const token=mentionToken.value;
  const start=token?.start??caret.value.start,end=token?.end??caret.value.end;
  const value=(token||start===0||/\s/u.test(draft.value[start-1]??'')?'':' ')+'@'+person.name+' ';
  if(draft.value.length+value.length-(end-start)>8000)return;
  if(stickerDraft.value){mixedComposer.value?.replaceAtCaret(start,end,value);return;}
  draft.value=draft.value.slice(0,start)+value+draft.value.slice(end);
  void nextTick(()=>{composer.value?.focus();composer.value?.setSelectionRange(start+value.length,start+value.length);trackCaret();});
}
function mentionKey(e:KeyboardEvent){
  if(e.isComposing || !suggestions.value.length)return;
  if(e.key==='Escape')dismissedToken.value=tokenKey.value;
  else if(e.key==='ArrowDown'||e.key==='ArrowUp'){
    mentionIndex.value=(mentionIndex.value+(e.key==='ArrowDown'?1:-1)+suggestions.value.length)%suggestions.value.length;
    void nextTick(()=>document.querySelector('.mention-list [aria-selected="true"]')?.scrollIntoView({block:'nearest'}));
  }else if((e.key==='Enter'&&!e.shiftKey)||e.key==='Tab')insertMember(suggestions.value[mentionIndex.value]??suggestions.value[0]!);
  else return;
  e.preventDefault();e.stopPropagation();
}
const assistantRoomId = ref('');
const assistantRoom = computed(() => roles.value.find(r => r.id === assistantRoomId.value) ?? selected.value ?? rooms.value[0]);
function setTaskRecognition(enabled: boolean) {
  if (!assistantRoom.value) return;
  assistantRoom.value.fileAssistantEnabled = enabled;
  if(!enabled)assistantRoom.value.desktopTaskRecognition = false;
  void persist();
}
const selectionBox = ref<HTMLInputElement>();
const follow = ref(true);
const contactId = ref('');
const commentId = ref('');
const comment = ref('');
const commentTarget = ref('');
const postFilter = ref('');
const confirmText = ref('');
let confirmed: (() => void | Promise<void>) | undefined;

const roleDraft = ref<Role>(newRole('base', ''));
const memberSearch=ref(''),memberPageIndex=ref(0);
const draftPeople=computed(()=>roles.value.filter(r=>r.kind==='role'&&!r.temporary&&r.id!==roleDraft.value.id));
const visibleMembers=computed(()=>memberPage(draftPeople.value,memberSearch.value,memberPageIndex.value));
watch(memberSearch,()=>{memberPageIndex.value=0;});
const worldDraft = ref({ name: '', copyRoles: true, copyMessages: false, copyKnowledge: true });
const profile = ref({ name: '', avatar: '' });
const providerDraft = ref({ id: '', name: '', base: '', model: '', hasKey: false, intentModel:'', key: '', clearKey: false });
const relationDraft = ref({ to: 'local-user', label: '', detail: '', otherDetail: '', use: true, group:false });
const postDraft = ref({ author: 'local-user', text: '', photoKey:'' });
const editingPost=ref<{id:string;world:string;author:string;text:string;photoKey:string}>(), processingPostImage=ref(false),savedPostsOnly=ref(false);
const sceneDraft = ref({ place: '', time: '', cast: [] as string[], facts: '', transition: '' });
const sceneReason = ref('');
const scenePending = ref<{ kind: 'send' | 'advance' | 'redo'; message?: string }>();
const sceneFormId = ref('');

const items = [
  { id: 'messages', title: '消息', icon: MessageCircle },
  { id: 'chapters', title: '章节手记', icon: BookOpen },
  { id: 'contacts', title: '联系人', icon: Users },
  { id: 'moments', title: '动态', icon: Cloud },
  { id: 'worlds', title: '世界线', icon: GitBranch },
  { id: 'files', title: '文件', icon: FileText },
] as const;
const roomQuery = computed(() => search.value.trim().toLowerCase());
const displayRooms = computed(() => rooms.value.filter(role => !roomQuery.value || (role.name+(role.temporary?' 临时':'')).toLowerCase().includes(roomQuery.value) ||
  role.messages.some(row => row.mode === mode.value && !row.revoked && row.text.toLowerCase().includes(roomQuery.value))));
const directory = computed(() => [...roles.value].sort((a, b) => a.name.localeCompare(b.name, 'zh-CN'))
  .filter(role=>!role.temporary && !role.scriptContactDetached)
  .filter(role => !roomQuery.value || [role.name, role.bio, role.signature].join(' ').toLowerCase().includes(roomQuery.value)));
const contact = computed(() => roles.value.find(role => role.id === contactId.value) ?? directory.value[0]);
const memoryProfileId=ref('');
const contactMemories = computed(() => contact.value ? [...roleMemories(contact.value)].sort((a, b) =>
  Number(b.pinned === true) - Number(a.pinned === true) || Number(b.updatedAt || 0) - Number(a.updatedAt || 0)) : []);
const postList = computed(() => data.value.posts.filter(post => post.world === world.value.id &&
  (!savedPostsOnly.value||post.saved) &&
  (!postFilter.value || post.author === postFilter.value)).sort((a, b) => b.at - a.at));
const worldEvents = computed(() => roles.value.flatMap(role => role.messages.filter(row => row.mode === 'story' && !row.revoked)
  .map(row => ({ ...row, owner: role.name, role }))).sort((a, b) => b.at - a.at).slice(0, 80));
const deviceFiles=ref<InstanceType<typeof DeviceSyncSettings>>();
const sendingFile=ref(false);
type TimelineMessage=Message & {deviceFile?:DeviceFile;fileResult?:DeviceFile};
const selectedMessages=computed<TimelineMessage[]>(()=>{
  const rows:TimelineMessage[]=messages.value.filter(m=>withinDisplayRange(streamKey.value,m.id));
  const ids=new Set(rows.map(m=>m.id));
  for(const f of deviceFiles.value?.historyFiles??[]){
    const captionId='file-caption-'+f.id;
    if(f.instruction && !ids.has(captionId))rows.push({id:captionId,mode:f.mode??mode.value,mine:true,at:f.created??1,text:f.instruction});
    rows.push({id:'file-'+f.id,mode:f.mode??mode.value,mine:!f.artifact,at:f.created??messages.value[0]?.at??1,
      text:[f.name,f.instruction].filter(Boolean).join(' '),deviceFile:f});
    const room=data.value.conversations.find(r=>r.id===f.room);
    const actor=assistantActor(data.value,room,f.instruction,f.actorId);
    if(f.answer)rows.push({id:'file-answer-'+f.id,mode:f.mode??mode.value,mine:false,at:f.answerAt??f.created??1,text:f.answer,fileResult:f,speaker:f.actorName||actor?.name,syncDetails:{speakerId:f.actorId||actor?.id}});
    if(f.review)rows.push({id:'file-review-'+f.id,mode:f.mode??mode.value,mine:false,at:(f.answerAt??f.created??1)+1,text:f.review.text,fileResult:f,speaker:f.review.name,syncDetails:{speakerId:f.review.id}});
  }
  return rows.filter(row=>(!favoriteOnly.value || row.favorite && !row.revoked) &&
    (!searchMessages.value || !row.revoked && row.text.toLowerCase().includes(searchMessages.value.trim().toLowerCase())))
    .filter(m=>!(m.id.startsWith("file-caption-") && !m.revoked && (deviceFiles.value?.historyFiles??[]).some(f=>m.id==="file-caption-"+f.id && !(f.hasCaption??!!f.instruction))))
    .sort((a,b)=>compareChatOrder(a,b) || Number(!!b.deviceFile)-Number(!!a.deviceFile));
});
const quotedRows = computed(() => new Map(messages.value.map(row => [row.id, row])));
const relationships = computed(() => data.value.relations.filter(row => row.from === contact.value?.id || row.to === contact.value?.id));
const ring = computed(() => {
  if (!contact.value) return [];
  const persons = relationships.value.map(edge => ({ id: edge.from === contact.value?.id ? edge.to : edge.from, label: edge.label }));
  if (!persons.some(person => person.id === 'local-user')) persons.unshift({ id: 'local-user', label: '未设置' });
  const visible = persons.slice(0, 6);
  return visible.map((person, index) => {
    const angle = 360 * index / visible.length - 90;
    const radians = angle * Math.PI / 180;
    return { ...person, angle, x: +(Math.cos(radians) * 32 + 50).toFixed(2), y: +(Math.sin(radians) * 34 + 50).toFixed(2) };
  });
});
const provider = computed(() => selected.value ? providerFor(selected.value) : undefined);
const defaultModel = computed(() => data.value.providers.find(row => row.id === data.value.defaultProvider));
const strict = computed(() => strictWorld(world.value));
const chatReady = computed(()=>!!provider.value || !!selected.value && usesRemote(selected.value));
const reviewLabels = { memory:'角色记忆', relationship:'关系变化', affinity:'好感估算', mode:'切换模式', scene:'剧情变化' };
const pendingReviews = computed(()=> (selected.value?.reviews??[]).filter(item=>
  selected.value?.messages.some(m=>m.id===item.source && m.mode===mode.value && !m.revoked) &&
  (item.kind!=='scene'||!selected.value?.temporary) && (item.kind!=='affinity'||world.value.affinityEnabled) && (item.kind!=='mode'||data.value.reviewSettings?.mode!==false)));
const forkAnchor = ref<{room:string;id:string}>();
const forkEvent = ref('');
const sceneReview = ref<Review>();
function dismissReview(room:Role,item:Review) {
  room.reviewedEvidence=[...(room.reviewedEvidence??[]),evidenceKey(item)].slice(-300);
  room.reviews=(room.reviews??[]).filter(r=>r.id!==item.id);void persist();
}
function acceptReview(room:Role,item:Review) {
  try {
    applySuggestion(data.value,room,item);
    if(item.kind==='scene'){
      openScene(); sceneDraft.value.facts=[sceneDraft.value.facts,item.value].filter(Boolean).join('\n').slice(-3000);
      sceneReview.value=item; return;
    }
    dismissReview(room,item);
    if(item.kind==='mode') selectMode(item.value as Mode);
    closeDialog();
  } catch(e){dialogError.value=String(e);}
}
function analyzeLatest(room:Role,score=false){
  const message=score?room.messages.filter(m=>!m.revoked&&!m.failed).slice(-1)[0]:
    room.messages.filter(m=>m.mode===mode.value&&!m.revoked&&!m.failed).slice(-1)[0];
  if(!message){notify('还没有可分析的消息。');return;}
  selectConversation(room,message.mode);navigate('messages');
  void reviewTurn(room,message.mode,message.id,true,score);
}
function showEvidence(room:Role, entry:RoleMemory) {
  const source=typeof entry.sourceRoom==='string'?roles.value.find(r=>r.id===entry.sourceRoom):room;
  const message=source?.messages.find(m=>!m.revoked && Array.isArray(entry.sourceIds) && entry.sourceIds.includes(m.id));
  if(source && message)void openOriginal(source,message);else notify('来源消息已不可用。');
}
function memberAvatar(message:Message,room:Role){
  if(message.syncDetails?.speakerId){
    const member=roles.value.find(r=>room.members.includes(r.id)&&r.id===message.syncDetails?.speakerId);
    if(member)return member.avatar;
  }
  return room.kind==='group' && message.speaker ?
    roles.value.find(r=>room.members.includes(r.id)&&r.name===message.speaker)?.avatar??'' : room.avatar;
}
function toggleAnalysis(key:'facts'|'mode'|'autoMemory'|'compactContext'|'compactMemory',checked:boolean){
  if(key==='autoMemory'||key==='compactContext'||key==='compactMemory')for(const role of data.value.conversations){
    const flags=role.memoryBehavior??={learning:true,autoSave:data.value.reviewSettings?.autoMemory!==false,
      compactContext:data.value.reviewSettings?.compactContext!==false,compactMemory:data.value.reviewSettings?.compactMemory!==false}
    flags[key==='autoMemory'?'autoSave':key]=checked
  }
  if(key==='mode')data.value.sharedPrefKeys=[...new Set([...(data.value.sharedPrefKeys??[]),'modeHints'])];
  data.value.reviewSettings={...data.value.reviewSettings,facts:data.value.reviewSettings?.facts!==false,mode:data.value.reviewSettings?.mode!==false,[key]:checked};
  void persist();
}
const dark = computed(() => data.value.theme === 'dark' || data.value.theme === 'system' && osDark.value);
const osDark = ref(false);
const media = window.matchMedia('(prefers-color-scheme: dark)');
const darkChanged = () => { osDark.value = media.matches; };
const timeFormat = new Intl.DateTimeFormat('zh-CN', { hour: '2-digit', minute: '2-digit', hour12: false });
const dateFormat = new Intl.DateTimeFormat('zh-CN', { month: 'short', day: 'numeric' });

function when(at: number, withDay = false) {
  if (!at || !Number.isFinite(at)) return '';
  return (withDay ? dateFormat.format(at) + ' ' : '') + timeFormat.format(at);
}
function nameFor(row: Message) {
  return row.mine ? data.value.profile.name : row.speaker || selected.value?.name || '角色';
}
function messagePreview(row?: Message) {
  return row ? row.revoked ? '消息已撤回' : (row.speaker ? row.speaker + '：' : '') + row.text : '暂无消息';
}
function scrollDown() {
  void nextTick(() => bottom.value?.scrollIntoView({ block: 'end' }));
  follow.value = true;
}
function onThreadScroll() {
  const node = list.value;
  follow.value = !node || node.scrollHeight - node.scrollTop - node.clientHeight < 90;
  const key = streamKey.value;
  if (!node || !key || searchMessages.value || favoriteOnly.value || page.value !== 'messages') return;
  const top = node.getBoundingClientRect().top;
  if(readingHint.value?.key===key){
    const mark=node.querySelector<HTMLElement>('[data-message-id="'+CSS.escape(readingHint.value.id)+'"]')?.getBoundingClientRect();
    if(mark && mark.bottom>top && mark.top<node.getBoundingClientRect().bottom)readingHint.value=undefined;
  }
  const anchor = [...node.querySelectorAll<HTMLElement>('[data-message-id]')].find(row => row.getBoundingClientRect().bottom > top + 2);
  const position = data.value.readingAt ?? (data.value.readingAt = {});
  const id = follow.value ? undefined : anchor?.dataset.messageId;
  if (position[key] === id) return;
  if (id) position[key] = id; else delete position[key];
  void persist(false);
}
function scrollToMessage(id: string, position: ScrollLogicalPosition = 'center') {
  const target = list.value?.querySelector<HTMLElement>(`[data-message-id="${CSS.escape(id)}"]`);
  if (!target) return false;
  target.scrollIntoView({ block: position });
  return true;
}
function revealMessage(id: string) {
  if (!scrollToMessage(id)) return;
  highlighted.value = id;
  clearTimeout(highlightTimer);
  highlightTimer = setTimeout(() => { highlighted.value = ''; }, 2400);
}
async function saveChapter(entry: import('./model').Chapter, remove: boolean) {
  if (entry.world !== world.value.id) throw new Error('请返回原世界线再保存');
  const previous = data.value.chapters;
  const rows = (previous ?? []).filter(c => c.world !== entry.world || c.id !== entry.id);
  if (!remove) rows.push(entry);
  data.value.chapters = rows;
  const pending = data.value.chapters;
  await persist();
  if (saveError.value) {
    if (data.value.chapters === pending) data.value.chapters = previous;
    throw new Error(saveError.value);
  }
}
async function openOriginal(role: Role, message: Message) {
  if (role.world !== world.value.id) return;
  requestedMessage = message.id;
  navigate('messages');
  searchMessages.value = ''; favoriteOnly.value = false;
  selectConversation(role, message.mode);
  await nextTick();
  revealMessage(message.id);
  requestedMessage = '';
}
function searchExcerpt(text: string) {
  const lower = text.toLowerCase();
  const hits = historyFilter.value.query.trim().toLowerCase().split(/\s+/).filter(Boolean).map(term => lower.indexOf(term)).filter(i => i >= 0);
  const start = hits.length ? Math.max(0, Math.min(...hits) - 28) : 0;
  return (start ? '…' : '') + text.slice(start, start + 160) + (text.length > start + 160 ? '…' : '');
}
watch([() => selected.value?.id, mode, page,transferOpen], () => {
  threadVisible.value=page.value==='messages' && !transferOpen.value && !!selected.value;
  searchMessages.value = ''; favoriteOnly.value = false; messageMenu.value = '';
  highlighted.value = '';
  if (page.value !== 'messages' || transferOpen.value || requestedMessage) return;
  const anchor = data.value.readingAt?.[streamKey.value];
  void nextTick(() => { if (!anchor || !scrollToMessage(anchor, 'start')) scrollDown();void nextTick(onThreadScroll); });
});
watch([streamKey, () => messages.value.length], ([key], [previous]) => { if (key === previous && follow.value) scrollDown(); });
watch(dark, value => { document.documentElement.dataset.theme = value ? 'dark' : 'light'; }, { immediate: true });

function focusThread() {
  if (page.value === 'messages' && selected.value && unread(selected.value)) { markRead(selected.value); void persist(); }
}
const locationNow=()=>({page:page.value,world:data.value.selectedWorld,room:data.value.selectedConversation,
  mode:mode.value,contact:page.value==='contacts'?contactId.value:'',settings:page.value==='settings'?settings.value:undefined});
type Visit=ReturnType<typeof locationNow>;
let visits:Visit[]=[], position=-1;
watch(()=>JSON.stringify(locationNow()),()=>{
  if(!ready.value)return;
  const here=locationNow();
  if(JSON.stringify(visits[position])===JSON.stringify(here))return;
  visits.splice(position+1);visits.push(here);
  if(visits.length>80)visits.shift();
  position=visits.length-1;
},{flush:'post'});
watch(ready,ok=>{if(ok){visits=[locationNow()];position=0;}});
function travel(step:number){
  if(modal.value||document.querySelector('dialog[open]'))return;
  for(let i=position+step;i>=0&&i<visits.length;i+=step){
    const dest=visits[i]!;
    if(!data.value.worlds.some(w=>w.id===dest.world))continue;
    const room=data.value.conversations.find(r=>r.world===dest.world&&r.id===dest.room);
    if(dest.room&&!room)continue;
    position=i;
    if(data.value.selectedWorld!==dest.world)selectWorld(dest.world);
    if(room)selectConversation(room,dest.mode);
    else {data.value.selectedConversation='';data.value.mode=dest.mode;}
    navigate(dest.page);
    if(dest.page==='contacts')contactId.value=dest.contact;
    if(dest.settings)settings.value=dest.settings;
    return;
  }
}
function sideMouse(e:MouseEvent){
  if(e.button!==3&&e.button!==4)return;
  e.preventDefault();
  if(e.type==='mouseup')travel(e.button===3?-1:1);
}
function keyboard(event: KeyboardEvent) {
  if (modal.value) return;
  if(event.altKey && (event.key==='ArrowLeft'||event.key==='ArrowRight')){
    event.preventDefault();if(!event.repeat)travel(event.key==='ArrowLeft'?-1:1);return;
  }
  if (event.ctrlKey && event.shiftKey && event.key.toLowerCase() === 'f') {
    event.preventDefault(); navigate('history'); return;
  }
  if (event.ctrlKey && event.key.toLowerCase() === 'k') {
    event.preventDefault();
    if (page.value !== 'contacts') navigate('messages');
    void nextTick(() => selectionBox.value?.focus());
  }
  if (event.key === 'Escape' && !modal.value) { roomMenu.value = ''; messageMenu.value = ''; worldMenu.value = false; }
}
onMounted(() => {
  void initialize();
  darkChanged(); media.addEventListener('change', darkChanged);
  window.addEventListener('focus', focusThread);
  window.addEventListener('keydown', keyboard);
  for(const event of ['mousedown','mouseup','auxclick'])window.addEventListener(event,sideMouse as EventListener,true);
});
onBeforeUnmount(() => {
  clearTimeout(highlightTimer);
  media.removeEventListener('change', darkChanged);
  window.removeEventListener('focus', focusThread);
  window.removeEventListener('keydown', keyboard);
  for(const event of ['mousedown','mouseup','auxclick'])window.removeEventListener(event,sideMouse as EventListener,true);
});

function navigate(destination: Page) {
  page.value = destination; search.value = ''; roomMenu.value = ''; messageMenu.value = '';
  if (destination === 'moments') {
    postFilter.value = '';
    savedPostsOnly.value = false;
  }
  if (destination === 'contacts') contactId.value = selected.value?.id ?? '';
  if (destination === 'history') void nextTick(() => historyBox.value?.focus());
}
function recordFile(action:string,name:string){
  data.value.activity=[...(data.value.activity??[]),{at:Date.now(),world:world.value.id,by:'文件助手',action,preview:name.slice(0,160)}].slice(-1000);
  void persist();
}
function shareRoomBook(){
  const rows=[...(world.value.lore??[])],ids=new Set(rows.map(e=>e.id));
  const extra=(assistantRoom.value?.lore??[]).filter(e=>!ids.has(e.id));
  if(rows.length+extra.length>400){notify('共享世界书最多400条');return;}
  world.value.lore=[...rows,...extra.map(e=>({...e}))];void persist();
  notify('已加入 '+extra.length+' 条本世界线共享设定');
}
function openRoom(role: Role) { navigate('messages'); selectConversation(role,role.freeWorld?'story':mode.value); }
async function forkCompanionRoom(roleId: string, name: string) {
  const expected = JSON.stringify(data.value);
  const next = forkForThisDesktop(data.value,roleId,name);
  await applySyncedWorkspace(next,expected,{at:Date.now(),world:next.selectedWorld,by:data.value.profile.name,action:'创建本机独立分支',preview:name.trim()});
  replyTo.value=undefined;
  navigate('messages');
  notify('已打开「' + name.trim() + '」，此分支的主动消息由这台电脑负责。');
}
function openRolePosts(role: Role) { navigate('moments'); postFilter.value = role.id; }
function setWorld(id: string) { selectWorld(id); worldMenu.value = false; contactId.value = ''; }
function openDialog(name: string) {
  modal.value = name; dialogError.value = '';
  void nextTick(() => { if (dialog.value && !dialog.value.open) dialog.value.showModal(); });
}
function closeDialog() { if(writingCards.value)return;resetCardQueue();dialog.value?.close(); modal.value = ''; sceneFormId.value = ''; draftingScene.value = false; draftingPost.value = false; postForm++; }
function confirmation(text: string, action: () => void | Promise<void>) {
  confirmText.value = text; confirmed = action; openDialog('confirm');
}
function editRole(role?: Role) {
  resetCardQueue();
  memberSearch.value='';memberPageIndex.value=0;
  roleDraft.value = role ? snapshot(role) : newRole(world.value.id, '');
  openDialog('role');
}
function openTemporary(id:string){
  const source=data.value.conversations.find(r=>r.id===id);
  if(!source||source.kind!=='role')return;
  const branch=temporaryConversation(source,mode.value);
  data.value.conversations.push(branch);
  roomMenu.value='';
  if(modal.value)closeDialog();
  navigate('messages');selectConversation(branch,mode.value);
  notify('已创建临时对话');
}
function storeRole() {
  const row = roleDraft.value;
  row.name = row.name.trim();
  if (!row.name) { dialogError.value = '请输入名称。'; return; }
  if(row.kind==='group' && (row.freeWorld ? row.members.length<1||row.members.length>12 : (row.members.length<2||row.members.length>50))){dialogError.value=row.freeWorld?'选择 1–12 位同世界线角色。':'请选择 2–50 位群成员。';return;}
  if(row.kind==='role')row.members=[];
  else if(row.members.reduce((total,id)=>total+(roles.value.find(r=>r.id===id)?.persona??row.actorCards?.[id]?.persona??'').length,0)>300000){dialogError.value='群成员设定合计最多 300000 字。';return;}
  if(row.freeWorld && row.kind==='group') row.presentActors=(row.presentActors??row.members).filter(id=>row.members.includes(id));
  else {delete row.freeWorld;delete row.presentActors;}
  const index = data.value.conversations.findIndex(role => role.id === row.id);
  row.tone = toneFor(row.name);
  if (index >= 0) {
    const current = data.value.conversations[index]!;
    if(current.provider!==row.provider||JSON.stringify(current.remoteBackend)!==JSON.stringify(row.remoteBackend))delete offlineRole.value[row.id];
    Object.assign(current, { name: row.name, tone: row.tone, avatar: row.avatar, coverKey:row.coverKey, freeWorld:row.freeWorld,presentActors:row.presentActors, kind: row.kind, members: [...row.members],
      bio: row.bio, signature: row.signature, palette: row.palette, greeting: row.greeting, persona: row.persona, provider: row.provider,remoteBackend:row.remoteBackend,lore:row.lore,sourceCardJson:row.sourceCardJson,cardNotes:row.cardNotes });
    if (!current.syncMemories?.length && !row.syncMemories?.length) current.notes = row.notes;
  } else {
    if (row.greeting.trim()) row.messages.push({
      id: makeId(), mode: row.freeWorld?'story':'dialogue', mine: false, text: row.greeting.trim(), at: Date.now(),
    });
    data.value.conversations.push(snapshot(row));
  }
  closeDialog();
  if (page.value === 'contacts') { contactId.value = row.id; void persist(); }
  else {
    const saved = data.value.conversations.find(role => role.id === row.id);
    if (saved) openRoom(saved);
  }
}
async function chooseCover(e:Event){
  const input=e.target as HTMLInputElement,file=input.files?.[0],row=roleDraft.value;input.value='';
  if(!file)return;
  try { const id=await storePhoto(file); if(roleDraft.value===row && modal.value==='role')row.coverKey=id; }
  catch(error){dialogError.value=String(error);}
}
function togglePin(role: Role) {
  role.pinned[mode.value] = !role.pinned[mode.value]; roomMenu.value = ''; void persist();
}
function toggleMute(role: Role) { role.muted = !role.muted; roomMenu.value = ''; void persist(); }
function removeConversation(role: Role) {
  roomMenu.value = '';
  confirmation(`删除「${role.name}」和它在当前世界线的对话、剧情与关联数据？`, () => deleteRole(role));
}
function openWorldForm(room?:Role,message?:Message) {
  forkEvent.value='';
  forkAnchor.value=room&&message?{room:room.id,id:message.id}:undefined;
  worldDraft.value = { name: '', copyRoles: true, copyMessages: false, copyKnowledge: true };
  openDialog('world');
}
function openEventBranch(id:string){openWorldForm();forkEvent.value=id;}
function storeWorld() {
  const { name, copyRoles, copyMessages, copyKnowledge } = worldDraft.value;
  if (!name.trim()) { dialogError.value = '请填写世界线名称。'; return; }
  if (data.value.worlds.some(item => item.name === name.trim())) { dialogError.value = '已有同名世界线。'; return; }
  if(forkEvent.value){
    try{forkAtSceneEvent(data.value,world.value,forkEvent.value,name);void persist();}
    catch(e){dialogError.value=String(e);return;}
  }else if(forkAnchor.value){
    const role=roles.value.find(r=>r.id===forkAnchor.value!.room), msg=role?.messages.find(m=>m.id===forkAnchor.value!.id);
    if(!role||!msg||msg.revoked){dialogError.value='来源已失效。';return;}
    forkAtMessage(data.value,role,msg,name);void persist();
  }else addWorld(name.trim(), copyRoles, copyMessages, copyKnowledge);
  closeDialog(); notify('已创建并切换到新世界线。');
}
function openProfile() { profile.value = snapshot(data.value.profile); openDialog('profile'); }
function storeProfile() {
  data.value.sharedPrefKeys=[...new Set([...(data.value.sharedPrefKeys??[]),'displayName'])];
  data.value.profile = { ...profile.value, name: profile.value.name.trim() || '我' };
  closeDialog(); void persist();
}
async function choosePicture(event: Event, target: 'role' | 'profile') {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file) return;
  if (!['image/png', 'image/jpeg', 'image/webp'].includes(file.type) || file.size > 350000) {
    dialogError.value = '请选择小于 350 KB 的 PNG、JPG 或 WebP。'; return;
  }
  const imageRole=roleDraft.value;
  const value = await new Promise<string>((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result));
    reader.onerror = reject;
    reader.readAsDataURL(file);
  }).catch(() => '');
  if (!value) { dialogError.value = '图片无法读取。'; return; }
  if (target === 'profile') profile.value.avatar = value; else imageRole.avatar = value;
}
async function addRolePack(pack:string,entries:RoleEntry[],worldId:string){
  const prepared=await Promise.all(entries.map(async entry=>({entry,id:await rolePackId(pack,entry.id,worldId)})));
  if(world.value.id!==worldId)throw Error('世界线已切换，请重新打开角色包');
  const used=new Set(data.value.conversations.map(r=>r.id)),names=new Set(data.value.conversations.filter(r=>r.world===worldId&&r.kind==='role').map(r=>r.name));
  const added:Role[]=[];
  for(const {entry,id} of prepared){
    if(used.has(id)||names.has(entry.card.name))continue;
    const row=newRole(worldId,entry.card.name);
    const render=(text:string)=>text.replace(/\{\{(char|user)\}\}/gi,(_,token:string)=>token.toLowerCase()==='char'?row.name:data.value.profile.name);
    Object.assign(row,entry.card,{id,bio:entry.bio,avatar:entry.avatar,stagePreset:entry.stagePreset,persona:render(entry.card.persona),greeting:render(entry.card.greeting)});
    if(entry.lore)row.lore=entry.lore;
    if(row.greeting)row.messages.push({id:makeId(),mode:'dialogue',mine:false,text:row.greeting,at:Date.now()});
    added.push(row);names.add(row.name);
  }
  if(added.length){
    if(data.value.conversations.length+added.length>2000)throw Error('导入后会超过 2000 个会话，请减少本次选择');
    data.value.conversations.push(...added);await persist();
    if(saveError.value){const ids=new Set(added.map(r=>r.id));data.value.conversations=data.value.conversations.filter(r=>!ids.has(r.id));throw Error(saveError.value);}
  }
  return added.length;
}
const transferText=ref('');
const transferRows=computed(()=>Object.values(data.value.transferMessages??{}).filter(r=>!r.cleared).sort((a,b)=>a.at-b.at||a.id.localeCompare(b.id)));
const transferList=ref<HTMLElement>()
const transferItems=computed(()=>[
  ...transferRows.value.map(row=>({id:row.id,at:row.at,text:row.text,file:undefined})),
  ...(deviceFiles.value?.transferFiles??[]).map(file=>({id:file.id,at:file.created??0,text:'',file}))
].sort((a,b)=>a.at-b.at||a.id.localeCompare(b.id)))
watch([transferOpen,()=>transferItems.value.length],async()=>{await nextTick();const list=transferList.value;if(list)list.scrollTop=list.scrollHeight})
watch([page,()=>world.value.id],()=>{transferOpen.value=false},{flush:'sync'})
const showTransfer=computed(()=>world.value.id==='base' && (!search.value || '文件传输助手'.includes(search.value)));
function openTransfer(){navigate('messages');transferOpen.value=true}
async function sendTransfer(){const text=transferText.value.trim();if(!text)return;const id=makeId();(data.value.transferMessages??={})[id]={id,text,at:Date.now()};const original=transferText.value;transferText.value='';await persist();if(saveError.value){delete data.value.transferMessages![id];if(!transferText.value)transferText.value=original}else chatPublished.value++}
function resetRoleHistory(room:Role){
  const worldId=room.world, id=room.id
  confirmation('清除「'+room.name+'」在世界线「'+world.value.name+'」的全部聊天记录、剧情续稿、待审建议和角色记忆？删除会随已选择的同步范围传到另一端。',async()=>{
    const role=data.value.conversations.find(r=>r.world===worldId&&r.id===id)
    if(!role||world.value.id!==worldId)return
    if(Object.keys(generating.value).length||Object.keys(reviewing.value).length){notify('请等待当前请求结束后重试');return}
    eraseFloors(role,new Set(role.messages.map(m=>m.id)));setRoleMemories(role,[])
    delete memoryStatus.value[id];role.contextResetAt=Date.now();role.stageRoute=undefined;role.reviews=[];role.reviewedEvidence=[]
    for(const key of Object.keys(promptSnapshots.value))if(key.startsWith(JSON.stringify([worldId,id]).slice(0,-1)+','))delete promptSnapshots.value[key]
    for(const lane of ['story','dialogue']){const key=id+':'+lane;delete data.value.drafts[key];if(data.value.privateDrafts)delete data.value.privateDrafts[key];if(data.value.photoDrafts)delete data.value.photoDrafts[key]}
    await persist();if(!saveError.value){chatPublished.value++;notify('已清除当前世界线的角色上下文和记忆')}
  })
}
async function copyRecord(s:string){try{await navigator.clipboard.writeText(s);notify('已复制')}catch(e){notify('复制失败：'+String(e))}}
async function pickTransfer(){try{await deviceFiles.value?.sendTransferFile()}catch(e){notify(String(e))}}
async function clearTransfer(){for(const r of transferRows.value){r.text='';r.cleared=true}for(const f of deviceFiles.value?.transferFiles??[])await deviceFiles.value?.handleCard(f,'remove');await persist();if(!saveError.value)chatPublished.value++}

const cardPages=ref<CardPage[]>([]),cardPage=ref(0),cardIssues=ref<string[]>([]),cardProgress=ref(''),removeCardPrompt=ref(false),writingCards=ref(false);
let cardWorker:Worker|undefined;
function resetCardQueue(){
  cardWorker?.terminate();cardWorker=undefined;cardPages.value=[];cardIssues.value=[];cardPage.value=0;cardProgress.value='';removeCardPrompt.value=false;
}
function showCardPage(index:number){
  const item=cardPages.value[index];if(!item)return;
  cardPage.value=index;roleDraft.value=item.role;dialogError.value='';removeCardPrompt.value=false;
}
function removeCardPage(){
  cardPages.value.splice(cardPage.value,1);
  if(!cardPages.value.length){closeDialog();notify('已清空导入队列');return}
  showCardPage(Math.min(cardPage.value,cardPages.value.length-1));
}
async function pickCardBatch(event:Event){
  const input=event.target as HTMLInputElement,files=Array.from(input.files??[]);input.value='';
  if(!files.length)return;
  resetCardQueue();
  const worldId=world.value.id;
  cardProgress.value='正在解析角色卡（0 / '+files.length+'）';
  const worker=new Worker(new URL('./cardBatch.worker.ts',import.meta.url),{type:'module'});
  cardWorker=worker;
  worker.onmessage=({data:result})=>{
    if(cardWorker!==worker)return;
    if(result.progress!==undefined){cardProgress.value='正在解析角色卡（'+result.progress+' / '+files.length+'）';return}
    resetCardQueue();
    if(modal.value!=='role'||world.value.id!==worldId)return;
    cardIssues.value=result.issues;cardPages.value=result.pages;showCardPage(0);
  };
  worker.onerror=()=>{if(cardWorker===worker){resetCardQueue();dialogError.value='解析中断，请重新选择卡片。'}};
  worker.postMessage({files,world:worldId,user:data.value.profile.name});
}
async function storeCards(){
  if(writingCards.value || cardProgress.value)return;
  const bad=invalidCard(cardPages.value);
  if(bad>=0){showCardPage(bad);dialogError.value='请检查这一页的名称和字段长度。';return}
  if(cardPages.value.some(p=>p.role.world!==world.value.id)){dialogError.value='世界线已变化，请取消后重新选择';return}
  if(data.value.conversations.length+cardPages.value.length>2000){dialogError.value='导入后超过 2000 个会话，请减少卡片。';return}
  const rows=finalizedCards(cardPages.value),ids=new Set(rows.map(r=>r.id));
  writingCards.value=true;
  try{
    data.value.conversations.push(...rows);
    await persist();if(saveError.value)throw Error(saveError.value);
    writingCards.value=false;closeDialog();notify('已导入 '+rows.length+' 个角色');
  }catch(e){
    data.value.conversations=data.value.conversations.filter(r=>!ids.has(r.id));dialogError.value=String(e);
  }finally{writingCards.value=false}
}
async function chooseCard(event: Event) {
  const selector = event.target as HTMLInputElement;
  const file = selector.files?.[0];
  selector.value = '';
  if (!file) return;
  const form=roleDraft.value;
  try {
    await applyCard(file,form,data.value.profile.name);
    if(form!==roleDraft.value || modal.value!=='role')return;
    dialogError.value = '';
  } catch (error) { dialogError.value = error instanceof Error ? error.message : String(error); }
}
async function exportCard(role: Role) {
  try {
    const exported=roleRecordCard(role);
    if (await invoke<boolean>('save_local_output', { text: JSON.stringify(exported, null, 2), kind: 'card' })) notify('已保存角色卡。');
  } catch (error) { notify(String(error)); }
}

function editProvider(existing?: Provider) {
  providerDraft.value = {intentModel:existing?.intentModel??'', ...(existing ?? { id: makeId(), name: '', base: '', model: '', hasKey: false }), key: '', clearKey: false };
  models.value = []; recognitionTest.value=''; openDialog('provider');
}
function validProvider() {
  const config = providerDraft.value;
  try {
    const base = new URL(config.base.trim());
    return (base.protocol === 'https:' || (base.protocol === 'http:' && ['localhost', '127.0.0.1', '[::1]'].includes(base.hostname))) &&
      !base.username && !base.password && !base.search && !base.hash;
  } catch { return false; }
}
const recognitionTest=ref('');
async function testRecognition(){
  const p=data.value.providers.find(r=>r.id===providerDraft.value.id);
  if(!p || !p.intentModel?.trim() || p.base!==providerDraft.value.base || p.intentModel!==providerDraft.value.intentModel){recognitionTest.value='请先保存当前接口与识别模型，再回来测试。';return;}
  loadingModels.value=true;
  recognitionTest.value='正在测试…';
  try {
    const raw=await invoke<string>('generate_reply',{id:p.id,base:p.base,model:p.intentModel,job:makeId(),messages:[{role:'system',content:'把请求分为 chat、docx、xlsx、pptx、workshop。只输出分类。'},{role:'user',content:'请把本周的安排整理成 Excel 工作簿。'}]});
    recognitionTest.value=raw.trim().toLowerCase()==='xlsx'?'连接正常，已识别为 Excel 任务。':'模型已回应，但未正确识别测试任务。';
  }catch(e){recognitionTest.value=String(e);}finally{loadingModels.value=false;}
}
async function listModels() {
  if (!validProvider()) { dialogError.value = '请填写 HTTPS 接口。localhost 支持 HTTP。'; return; }
  const existing = data.value.providers.find(item => item.id === providerDraft.value.id);
  if (existing?.hasKey && new URL(existing.base).origin !== new URL(providerDraft.value.base).origin && !providerDraft.value.key.trim()) {
    dialogError.value = '接口主机已更换。先填入新密钥，或保存移除旧密钥再读取列表。'; return;
  }
  loadingModels.value = true; dialogError.value = '';
  try {
    models.value = await invoke<string[]>('fetch_models', {
      id: providerDraft.value.id, base: providerDraft.value.base, key: providerDraft.value.key || null,
    });
    if (!models.value.length) dialogError.value = '接口未列出可选模型，可以手动填写。';
  } catch (error) { dialogError.value = String(error); }
  finally { loadingModels.value = false; }
}
async function storeProvider() {
  if (busy.value) return;
  const { id, name, base, model, hasKey, key, clearKey } = providerDraft.value;
  if (!validProvider() || !name.trim() || !model.trim()) { dialogError.value = '请填写配置名称、接口和模型。'; return; }
  const previous = data.value.providers.find(row => row.id === id);
  if (hasKey && !key && !clearKey && previous) {
    const from = new URL(previous.base).origin;
    const to = new URL(base).origin;
    if (from !== to) { dialogError.value = '接口主机已更换，请填写新密钥或选择移除旧密钥。'; return; }
  }
  busy.value = true; dialogError.value = '';
  try {
    const previousRows=data.value.providers,previousDefault=data.value.defaultProvider;
    const config = { id, name: name.trim(), base: base.trim(), model: model.trim(), intentModel:providerDraft.value.intentModel.trim(), hasKey: key.trim() ? true : hasKey && !clearKey };
    data.value.providers = [...data.value.providers.filter(row => row.id !== id), config];
    if (!data.value.defaultProvider) data.value.defaultProvider = id;
    await persist(true,key||clearKey?[id,key.trim()]:undefined);
    if(saveError.value){data.value.providers=previousRows;data.value.defaultProvider=previousDefault;throw Error(saveError.value);}
    closeDialog(); notify('已保存模型配置。');
  } catch (error) { dialogError.value = String(error); }
  finally { busy.value = false; }
}
function preset(base: string, name: string, model: string) {
  providerDraft.value.base = base; providerDraft.value.name = name; providerDraft.value.model = model;
}
function modelSettings() { navigate('settings'); settings.value = 'model'; }
function removeProvider(row: Provider) {
  confirmation(`删除模型配置「${row.name}」？使用它的会话会回到默认模型。`, async () => {
    try {
      const previousRows=data.value.providers,previousDefault=data.value.defaultProvider;
      const assigned=data.value.conversations.filter(r=>r.provider===row.id);
      data.value.providers = data.value.providers.filter(item => item.id !== row.id);
      if (data.value.defaultProvider === row.id) data.value.defaultProvider = data.value.providers[0]?.id ?? '';
      for(const role of assigned)role.provider='';
      await persist();
      if(saveError.value){data.value.providers=previousRows;data.value.defaultProvider=previousDefault;for(const role of assigned)role.provider=row.id;throw Error(saveError.value);}
      await invoke('save_secret',{id:row.id,key:''});
    } catch (error) { notify(String(error)); }
  });
}

const planSource=ref<{room:Role;message:Message}>();
function openPlan(room:Role,message:Message){
  planSource.value={room,message};messageMenu.value='';openDialog('plan');
}
async function commitPlan(mark:PlanMark|undefined,version:string,previous:unknown){
  const origin=planSource.value;
  const room=roles.value.find(r=>r.id===origin?.room.id);
  const message=room?.messages.find(m=>m.id===origin?.message.id);
  if(!room||!message)throw Error('会话或世界线已改变。');
  if(mark?.told.some(id=>!roles.value.some(r=>r.id===id && r.kind==='role' && !r.freeWorld)))throw Error('知情角色已变化，请重新选择。');
  savePlanMark(room,message,mark,version,previous);
  await persist();
  if(saveError.value){
    if(message.syncDetails?.planMark===mark || JSON.stringify(message.syncDetails?.planMark)===JSON.stringify(mark)){
      const details={...message.syncDetails};
      if(previous)details.planMark=previous;else delete details.planMark;
      message.syncDetails=details;
    }
    throw Error(saveError.value);
  }
}
const pickingFloors=ref(false), floorIds=ref<string[]>([]);
const latestReply=computed(()=>messages.value.filter(m=>!m.mine&&!m.failed&&!m.revoked&&!m.scriptHidden&&m.text.trim()).sort(compareChatOrder).slice(-1)[0]);
const revisionTarget=ref(''),revisionAdvice=ref(''),revisionModel=ref(''),rewriting=ref(false);
watch(streamKey,()=>{pickingFloors.value=false;floorIds.value=[];if(['rewrite','chatModel'].includes(modal.value))closeDialog()});
function removePicked(){
  const room=selected.value, key=streamKey.value,ids=new Set(floorIds.value);
  if(!room||!ids.size)return;
  confirmation('永久删除所选的 '+ids.size+' 条消息？删除后将从聊天记录和后续对话上下文中移除。',async()=>{
    if(streamKey.value!==key||generating.value[key])return;
    eraseFloors(room,ids);
    if(replyTo.value && ids.has(replyTo.value.id))replyTo.value=undefined;
    floorIds.value=[];pickingFloors.value=false;
    await persist();if(saveError.value)notify(saveError.value);
  });
}
function beginRevision(row:Message){
  revisionTarget.value=row.id;revisionAdvice.value='';revisionModel.value='';messageMenu.value='';openDialog('rewrite');
}
async function reviseFloor(){
  const room=selected.value,row=latestReply.value,key=streamKey.value;
  if(!room||!row||row.id!==revisionTarget.value||rewriting.value)return;
  const p=revisionModel.value?data.value.providers.find(p=>p.id===revisionModel.value):providerFor(room);
  const remote=!revisionModel.value&&usesRemote(room);
  if(!p&&!remote){dialogError.value='请先配置聊天模型。';return}
  const original=row.text, oldStage=row.stage;
  rewriting.value=true;
  try{
    const history=messagePrompt(data.value,room,mode.value,row.id);
    history.push({role:'user',content:'只输出最新回复的替换正文，保留发言人、视角和交流方式。发言人：'+nameFor(row)+(row.stage?'。这是演出台词，只给出不超过320字的新台词。':'')+'。原回复：'+original+'\n修改意见：'+revisionAdvice.value});
    const req={id:p?.id??'',model:p?.model??'',base:p?.base??'',job:makeId(),messages:history};
    const text=(remote?await generateConversationReply(data.value,room,req):await withChatRequest(key,req,data.value.providers,()=>modal.value==='rewrite'&&key===streamKey.value)).trim();
    if(!text)throw Error('模型返回了空正文');
    if(modal.value!=='rewrite'||key!==streamKey.value||room!==selected.value||row!==latestReply.value||row.text!==original||generating.value[key])throw Error('会话内容已变化，请重新选择。');
    const conflict=sceneConflict(world.value,room,mode.value,text);
    if(conflict)throw Error(conflict.reason);
    if(row.stage && text.length>320)throw Error('演出台词超过 320 字，请缩短后重试。');
    if(row.stage){row.stage={...row.stage,line:text,event:undefined};row.text=(row.stage.narration?row.stage.narration+'\n\n':'')+row.stage.speaker+'：「'+text+'」'}else row.text=text;
    try{await persist();if(saveError.value)throw Error(saveError.value)}catch(error){row.text=original;row.stage=oldStage;throw error}
    if(modal.value==='rewrite')closeDialog();
  }catch(e){if(modal.value==='rewrite')dialogError.value=String(e);else notify(String(e))}
  finally{rewriting.value=false}
}
function messageAction(row: Message, action: 'reply' | 'copy' | 'save' | 'revoke' | 'retry') {
  messageMenu.value = '';
  const role = selected.value;
  if (!role) return;
  if (action === 'reply') { replyTo.value = row; composer.value?.focus(); }
  if (action === 'copy') void navigator.clipboard.writeText(row.text).then(() => notify('已复制。')).catch(() => notify('剪贴板不可用。'));
  if (action === 'save') { row.favorite = !row.favorite; void persist(); }
  if (action === 'revoke') confirmation('撤回这条本地消息？', () => revoke(role, row));
  if (action === 'retry') requestTurn('redo', row.id);
}
function openScene(conflict?: SceneConflict, action?: typeof scenePending.value) {
  sceneReview.value=undefined;
  const scene = world.value.scene;
  const movers = selected.value && action ? roleCast(selected.value) : [];
  const location = conflict?.place ?? scene?.place ?? '';
  const samePlace = location === scene?.place;
  const startingCast = samePlace ? scene?.cast ?? [] : [];
  const available = new Set(roles.value.filter(person => !person.temporary && person.kind === 'role').map(person => person.id));
  const cast = [...new Set([...startingCast, ...(movers.length ? [movers[0]!] : [])])].filter(id => available.has(id));
  sceneDraft.value = { place: location, time: conflict?.time ?? scene?.time ?? '', cast,
    facts: samePlace ? scene?.facts ?? '' : '', transition: '' };
  sceneReason.value = conflict?.reason ?? '';
  scenePending.value = action;
  sceneFormId.value = makeId();
  openDialog('scene');
}
const openMessageView=ref('');
watch(streamKey,()=>{openMessageView.value=''});
const enabledScripts=computed(()=>addons.value.scripts.filter(s=>s.enabled && !s.folderOff && (!s.presetOwner || s.presetOwner===(addons.value.registry?.preset??"KivotosChat")) && (!s.cardOwner || s.cardOwner===selected.value?.name)));
const runningScripts=computed(()=>{
  const scripts=enabledScripts.value;
  if(!addons.value.extension?.runtime.includes('kivotos.card-scripts.v1'))return scripts;
  const seen=new Set<string>();
  return scripts.flatMap(s=>{
    if(s.consoleMode||!s.cardOwner||!s.cardGroup||scriptGrant(s,"request")||scriptGrant(s,"update"))return [s];
    if(seen.has(s.cardGroup))return [];
    seen.add(s.cardGroup);
    const companions=scripts.filter(other=>other.cardGroup===s.cardGroup&&!other.consoleMode&&!scriptGrant(other,"request")&&!scriptGrant(other,"update"));
    return companions.length===1?[s]:[{...s,companions,content:'await globalThis[Symbol.for("kivotos.card-scripts.v1")]()'}];
  });
});
const scriptFrames=shallowReactive(new Map<string,{openConsole:()=>Promise<void>;runtimeButton?:string}>());
function bindFrame(id:string,frame:any){if(frame)scriptFrames.set(id,frame);else scriptFrames.delete(id)}
const extensionRows=computed(()=>addons.value.extension && (openMessageView.value || runningScripts.value.length) ? (selected.value?.messages??[]).filter(m=>m.mode===mode.value&&!m.revoked&&!m.failed).sort(compareChatOrder).map(m=>({id:m.id,name:nameFor(m),text:m.text,mine:m.mine,hidden:m.scriptHidden===true,system:m.scriptSystem===true})):[]);
async function extensionRecords(key:string,request:Record<string,unknown>){
  const room=selected.value;
  const settingsScope=key==='settings:global'&&!room;
  if(!settingsScope&&(!room||key!==streamKey.value))throw new Error('当前会话已切换');
  if(!room&&!['registry.read','registry.write'].includes(String(request.kind)))throw new Error('请先打开会话');
  if(request.kind==='generation.stop'&&room){
    const job=generating.value[key];if(job&&(request.job==='*'||request.job===job))interrupted(room,mode.value);return {};
  }
  if(request.kind==='registry.read'||request.kind==='registry.write'){
    if(!addons.value.extension)throw Error('插件已卸载');
    if(request.kind==='registry.write'){
      if((request.revision??null)!==(addons.value.epoch??null))throw Error('脚本列表已变化，请重新读取');
      const scripts=request.scripts as typeof addons.value.scripts;
      const registry=request.registry as Record<string,unknown>;
      if(!Array.isArray(scripts)||scripts.length>500||scripts.some(s=>!s||typeof s.id!=='string'||!s.id||typeof s.content!=='string'||typeof s.name!=='string'||!s.name.trim()||typeof s.enabled!=='boolean'||s.messageId!==undefined)
        ||new Set(scripts.map(s=>s.id)).size!==scripts.length||!registry||Array.isArray(registry)||typeof registry!=='object'||JSON.stringify([scripts,registry]).length>1073741824)throw Error('脚本列表无效');
      if(changesScriptTree(scripts,registry))try{localStorage.setItem('chat-extension-tree-backup',JSON.stringify({extension:addons.value.extension.id,scripts:addons.value.scripts,registry:addons.value.registry??{}}));}catch{}
      saveAddons({...addons.value,scripts,registry});
    }
    return snapshot({scripts:addons.value.scripts,registry:addons.value.registry??{},revision:addons.value.epoch??null});
  }
  if(!room)throw new Error('请先打开会话');
  if(typeof request.kind==='string'&&request.kind.startsWith('characters.')){
    const list=roles.value.filter(r=>r.kind==='role'&&r.world===room.world&&!r.scriptContactDetached);
    const target=list.find(r=>r.id===request.id);
    if(request.kind==='characters.list')return {rows:list.map(r=>({id:r.id,name:r.name}))};
    if(request.kind==='characters.read'){if(!target)throw Error('找不到角色卡');return contactRecord(target)}
    if(request.kind==='characters.history'){
      const role=request.id===room.id?room:roles.value.find(r=>r.id===request.id&&r.world===room.world&&r.kind==='role');
      if(!role||!['dialogue','story'].includes(String(request.mode)))throw Error('聊天记录不存在');
      return {rows:scriptHistory(role,request.mode as Mode,data.value.profile.name)};
    }
    if(request.kind==='characters.delete'){
      if(!target)return {deleted:false};
      if(contactRecord(target).revision!==request.revision)throw Error('角色卡已变化');
      if(target.messages.length&&request.deleteChats!==true){
        target.scriptContactDetached=true;await persist();
        if(saveError.value){target.scriptContactDetached=false;throw Error(saveError.value)}return {deleted:true};
      }
      deleteRole(target);await persist();if(saveError.value)throw Error(saveError.value);return {deleted:true};
    }
    if(request.kind==='characters.write'){
      const next=scriptCharacter(target,room.world,request);
      if(!target&&list.some(r=>r.name===next.name))throw Error('角色名已存在');
      const prior=target?{name:target.name,persona:target.persona,bio:target.bio,greeting:target.greeting,avatar:target.avatar,scriptCard:target.scriptCard}:null;
      if(target)Object.assign(target,next);else data.value.conversations.push(next);
      await persist();
      if(saveError.value){
        if(target&&prior&&contactRecord(target).revision===contactRecord(next).revision)Object.assign(target,prior);
        else if(!target)data.value.conversations=data.value.conversations.filter(r=>r.id!==next.id);
        throw Error(saveError.value)
      }
      return contactRecord(next);
    }
    throw Error('未知角色卡操作');
  }
  if(request.kind==='trigger'){
    if(!chatReady.value||generating.value[key])throw new Error('会话未就绪或已有回复正在生成');
    if(!await generate(room,mode.value))throw new Error(lastError.value[key] || '会话未完成生成');
    return {};
  }
  if(request.kind==='book.prompt'){
    const matches=roleWorldbookMatches(room,data.value.worlds.find(w=>w.id===room.world),String(request.query??'').slice(-3000),mode.value);
    return {text:matches.map(entry=>entry.title+'\n'+entry.text).join('\n\n')};
  }
  if(request.kind==='book.read')return scriptBook(room);
  if(request.kind==='book.write'){
    const old=room.lore;
    room.lore=editScriptBook(room,request);
    const written=room.lore;
    await persist();
    if(saveError.value){if(room.lore===written)room.lore=old;throw new Error(saveError.value)}
    return scriptBook(room);
  }
  if(request.kind!=='messages')throw new Error('未知脚本操作');
  const old=room.messages;
  room.messages=editScriptMessages(room,mode.value,request);
  const written=room.messages;
  await persist();
  if(saveError.value){if(room.messages===written)room.messages=old;throw new Error(saveError.value)}
  if(key!==streamKey.value)throw new Error('当前会话已切换');
  return {rows:extensionRows.value.map(row=>({...row}))};
}
function editExtensionDraft(before:string,text:string){
  if(draft.value===before)draft.value=text;
  return draft.value;
}
function extensionSend(text:string){
  if(draft.value || deviceFiles.value?.pendingFile || data.value.photoDrafts?.[streamKey.value]){notify('请先发送或清空当前草稿');return}
  draft.value=text;requestTurn('send');
}
function requestTurn(kind: 'send' | 'advance' | 'redo', message?: string) {
  const role = selected.value;
  if (!role) return;
  if (!chatReady.value) { modelSettings(); return; }
  const text = kind === 'send' ? draft.value : '';
  const conflict = sceneConflict(world.value, role, mode.value, text);
  if (conflict) { openScene(conflict, { kind, message }); return; }
  if (kind === 'send') { scrollDown(); void send(); }
  else void generate(role, mode.value, { advance: kind === 'advance', through: message });
}
async function sendDraft(){
  if(sendingFile.value)return;
  cancelRecognition();
  if(deviceFiles.value?.pendingFile){
    groupTurns.value?.stop();
    if(data.value.photoDrafts?.[streamKey.value]){notify('请先移除图片或附件，再分别发送。');return;}
    const key=streamKey.value,source=draft.value,quoted=replyTo.value?.id;
    sendingFile.value=true;
    try{
      const file=await deviceFiles.value.submitAttachment(source);
      if(file){
        const tools=deviceFiles.value.canAnalyze(file);
        try{await postAttachment(file,quoted,!tools);}catch(e){await deviceFiles.value.restoreAttachment(file);throw e;}
        if(tools)void deviceFiles.value.handleCard(file,'ask');
        if(key===streamKey.value && replyTo.value?.id===quoted)replyTo.value=undefined;
        if((data.value.drafts[key]??'')===source){delete data.value.drafts[key];void persist();}
        if(key===streamKey.value)scrollDown();
      }
    }catch(e){notify(String(e));}finally{sendingFile.value=false;}
    return;
  }
  groupTurns.value?.stop();
  const room=selected.value,source=draft.value,lane=mode.value,p=provider.value,key=streamKey.value;
  if(!room)return;
  if(!assistantEnabled(room)||room.desktopTaskRecognition!==true||lane!=='dialogue'||readingQuestion(source)||data.value.photoDrafts?.[key]||!chatReady.value){requestTurn('send');return;}
  const quoted=replyTo.value?.id;
  const seq=++routing;
  const message=await send(true);
  if(!message)return;
  scrollDown();
  const files=deviceFiles.value;
  const candidates=files?.historyFiles.filter(f=>!f.artifact&&f.ready&&!f.removed).sort((a,b)=>(b.created??0)-(a.created??0))??[];
  const recent=candidates.find(f=>source.includes(f.name))??candidates.find(f=>quoted==='file-caption-'+f.id)??candidates[0];
  const material=recent&&refersToMaterials(source,[recent.name])?recent:undefined;
  const actor=assistantActor(data.value,room,source);
  let format:TaskFormat|DeliveryKind|undefined=(material?deliveryFormat(source):undefined)??localTask(source);
  if(!format&&p?.intentModel?.trim()){
    const job=makeId();
    recognitions[key]={key,job,message:message.id,seq,at:Date.now(),actorName:actor?.name||room.name,actorId:actor?.id||room.id};
    void nextTick(()=>{if(streamKey.value===key)scrollDown();});
    try{
      format=parseTaskIntent(await invoke<string>('generate_reply',{id:p.id,base:p.base,model:p.intentModel.trim(),job,messages:[
        {role:'system',content:'判断是否明确委托制作文件。只输出 chat、docx、xlsx、pptx、md、txt、csv、html、json 或 workshop。咨询、否定、剧情选 chat。'},
        {role:'user',content:source.slice(0,3000)}]}));
    }catch{if(recognitions[key]?.seq===seq)notify('任务识别不可用，本条按普通聊天回复。');}
    if(recognitions[key]?.seq!==seq)return;
    delete recognitions[key];
  }
  if(format){
    taskChoices[key]={key,role:room.id,world:room.world,lane,text:source,format,message:message.id,file:material,at:Date.now(),actorName:actor?.name||room.name,actorId:actor?.id||room.id};
    void nextTick(()=>{if(streamKey.value===key)scrollDown();});
  }else void generate(room,lane,{through:message.id});
}
async function confirmScene() {
  if (busy.value) return;
  const action = scenePending.value;
  const role = action ? selected.value : undefined;
  busy.value = true; dialogError.value = '';
  try {
    if(sceneReview.value && selected.value) applySuggestion(data.value,selected.value,sceneReview.value);
    await commitScene(sceneDraft.value, role, action?.kind === 'send' ? draft.value : '');
    if (saveError.value) { dialogError.value = saveError.value; return; }
    if(sceneReview.value && selected.value) dismissReview(selected.value,sceneReview.value);
    closeDialog();
    if (action) requestTurn(action.kind, action.message);
    else notify('已确认场景。');
  } catch (error) { dialogError.value = error instanceof Error ? error.message : String(error); }
  finally { busy.value = false; }
}
async function draftTransition() {
  const config = provider.value;
  if (!config || !sceneDraft.value.place.trim() || draftingScene.value) return;
  const marker = sceneFormId.value;
  const previous = world.value.scene;
  const next = snapshot(sceneDraft.value);
  dialogError.value = ''; draftingScene.value = true;
  try {
    const text = await invoke<string>('generate_reply', { id: config.id, base: config.base, model: config.model,
      messages: [
        { role: 'system', content: '写一段可编辑的中文剧情过渡，80–220字，交代怎样离开旧场景、过了多久、如何抵达、哪些人在场。与新旧地点、时间和名单一致，不替用户决定重大行动，只输出过渡正文。' },
        { role: 'user', content: `旧场景：${previous?.place ?? '未设'} ${previous?.time ?? ''}，${(previous?.cast ?? []).map(roleName).join('、')}。\n新场景：${next.place} ${next.time}，${next.cast.map(roleName).join('、')}。\n用户本次草稿：${draft.value.slice(0, 1000)}` },
      ],
    });
    if (sceneFormId.value === marker) sceneDraft.value.transition = text.trim().slice(0, 1600);
  } catch (error) { if (sceneFormId.value === marker) dialogError.value = String(error); }
  finally { if (sceneFormId.value === marker) draftingScene.value = false; }
}
function composerKey(event: KeyboardEvent) {
  if (event.key === 'Enter' && !event.isComposing && !event.shiftKey) {
    event.preventDefault();
    if (draft.value.trim() || data.value.photoDrafts?.[streamKey.value] || deviceFiles.value?.pendingFile) void sendDraft();
  }
}
function openRelation(role: Role, target = 'local-user') {
  contactId.value = role.id;
  const row = data.value.relations.find(item => (item.from === role.id && item.to === target) || (item.from === target && item.to === role.id));
  relationDraft.value = { to: target, label: row?.label ?? '', detail: row?.from === role.id ? row.detail : row?.otherDetail ?? '',
    otherDetail: row?.from === role.id ? row.otherDetail ?? '' : row?.detail ?? '', use: row?.use ?? true, group:row?.syncRoomEnabled??false };
  openDialog('relation');
}
function storeRelation() {
  const role = contact.value;
  if (!role) return;
  const { to, label, detail, otherDetail, use,group } = relationDraft.value;
  if (to === role.id || (to !== 'local-user' && !roles.value.some(item => item.id === to))) return;
  const existing = data.value.relations.find(item => (item.from === role.id && item.to === to) || (item.from === to && item.to === role.id));
  data.value.relations = data.value.relations.filter(item => item !== existing);
  if (label.trim()) data.value.relations.push({ ...existing, from: role.id, to, label: label.trim(), detail: detail.trim(), otherDetail: otherDetail.trim(), use,syncRoomEnabled:group });
  closeDialog(); void persist();
}
function openPost(author = 'local-user') {
  editingPost.value=undefined;processingPostImage.value=false;postDraft.value = { author, text: '',photoKey:'' }; openDialog('post');
}
function editPost(post:typeof postList.value[number]){
  openPost(post.author);
  postDraft.value={author:post.author,text:post.photoKey&&post.text==='[图片动态]'?'':post.text,photoKey:post.photoKey??''};
  editingPost.value={id:post.id,world:post.world,author:post.author,text:post.text,photoKey:post.photoKey??''};
}
async function choosePostImage(event:Event){
  const input=event.target as HTMLInputElement,file=input.files?.[0];input.value='';
  if(!file)return;
  const form=postForm;processingPostImage.value=true;
  try{const key=await storePhoto(file);if(form===postForm)postDraft.value.photoKey=key;}
  catch(error){if(form===postForm)dialogError.value=String(error);}
  finally{if(form===postForm)processingPostImage.value=false;}
}
async function writePostDraft() {
  const role = roles.value.find(item => item.id === postDraft.value.author);
  const config = role && providerFor(role);
  if (!role || (!config&&!usesRemote(role))) { dialogError.value = '请先为角色配置聊天模型。'; return; }
  if (draftingPost.value) return;
  const form = postForm;
  draftingPost.value = true;
  try {
    const text = (await generateConversationReply(data.value,role,{ job:makeId(),id: config?.id??'', base: config?.base??'', model: config?.model??'',
      messages: [{ role: 'system', content: `你是${role.name}。${role.persona.slice(0, 5000)}\n像真人在好友动态里分享一件近期小事，正文80字内。` },
        { role: 'user', content: postDraft.value.text || '写一条日常动态草稿。' }],
    })).slice(0, 4000);
    if (postForm === form && postDraft.value.author===role.id) postDraft.value.text = text;
  } catch (error) { if (postForm === form) dialogError.value = String(error); }
  finally { if (postForm === form) draftingPost.value = false; }
}
function publishPost() {
  const {author,photoKey}=postDraft.value,text=postDraft.value.text.trim()||(photoKey?'[图片动态]':'');
  if (!text||processingPostImage.value||draftingPost.value) return;
  const old=editingPost.value;
  if(old){
    const post=data.value.posts.find(p=>p.id===old.id&&p.author===old.author&&p.world===old.world);
    if(!post||post.text!==old.text||(post.photoKey??'')!==old.photoKey){dialogError.value='动态已更新，请重新打开编辑。';return;}
    post.text=text;post.photoKey=photoKey||undefined;void persist();
  }else makePost(author,text,photoKey||undefined);
  closeDialog();
}
function toggleLike(post: typeof postList.value[number]) { post.liked = !post.liked; void persist(); }
type FeedPost=typeof postList.value[number];
const postKey=(p:FeedPost)=>[p.world,p.author,p.id].join('/');
const commentName=(line:FeedPost['comments'][number])=>line.author==='local-user'?data.value.profile.name:line.name;
function commentsWithTargets(p:FeedPost){
  const byId=new Map(p.comments.map(c=>[c.id,c]));
  return p.comments.map(line=>({line,target:line.replyTo?byId.get(line.replyTo):undefined}));
}
function submitComment(post: typeof postList.value[number]) {
  if (!comment.value.trim()||commentId.value!==postKey(post)) return;
  const target = post.comments.find(c => c.id === commentTarget.value);
  const actor = target?.author && target.author !== 'local-user' ? target.author : post.author;
  const at = Date.now();
  post.comments.push({ id: makeId(), text: comment.value.trim(), name: data.value.profile.name, at, author: 'local-user',
    replyTo: target?.id, replyActor: actor, replyAt: actor !== 'local-user' ? at + randomBetween(60,600)*1000 : undefined });
  comment.value = ''; commentId.value = ''; commentTarget.value = ''; void persist();
}
function replyOnPost(post: typeof postList.value[number], target = '') {
  if (commentId.value !== postKey(post)) comment.value='';
  commentId.value=postKey(post); commentTarget.value=target;
  void nextTick(()=>document.getElementById('comment-'+postKey(post))?.focus());
}
async function runBackup(action: 'android' | 'save' | 'restore') {
  if (backupBusy.value) return;
  backupBusy.value = true;
  try {
    if (action === 'android') {
      const counts = await pickAndroidBackup();
      if (counts) notify(`已导入 ${counts.worlds} 条世界线、${counts.roles} 个会话、${counts.messages} 条消息、${counts.posts} 条动态。`);
    } else if (action === 'save') {
      if (await saveBackup()) notify('已保存桌面备份。');
    } else if (await restoreBackup()) notify('已恢复桌面工作区。模型密钥需要重新填写。');
  } catch (error) { notify(String(error)); }
  finally { backupBusy.value = false; }
}
const scoreInput = ref('');
const memoryForm = ref({ role: '', id: '', topic: '', text: '', saved: '' });
function editMemory(role: Role, entry?: RoleMemory) {
  memoryForm.value = { role: role.id, id: entry?.id ?? '', topic: String(entry?.topic ?? ''), text: String(entry?.text ?? ''),
    saved: entry ? JSON.stringify([entry.topic, entry.text]) : '' };
  openDialog('memory');
}
function storeMemory() {
  const form = memoryForm.value;
  const role = roles.value.find(item => item.id === form.role);
  if (!role) { closeDialog(); return; }
  const records = roleMemories(role);
  const old = records.find(m => m.id === form.id);
  if (form.id && (!old || JSON.stringify([old.topic, old.text]) !== form.saved)) {
    dialogError.value = '这条记忆已有更新。请关闭后重新打开。'; return;
  }
  if (!form.text.trim() || !form.topic.trim()) { dialogError.value = '请填写主题和内容。'; return; }
  if (old && old.topic === form.topic.trim() && old.text === form.text.trim()) { closeDialog(); return; }
  const at = Date.now();
  const entry = { id: old?.id ?? makeId(), topic: form.topic.trim(), text: form.text.trim(), enabled: old?.enabled !== false,
    pinned: old?.pinned === true, createdAt: old?.createdAt ?? at, updatedAt: at, origin: 'manual', keywords: old?.keywords ?? [] };
  if(old) blockHistoricalSources(role,old);
  setRoleMemories(role, [...records.filter(m => m.id !== entry.id), entry]);
  void persist(); closeDialog();
}
function changeMemory(role: Role, id: string, action: 'pin' | 'enable' | 'delete') {
  const apply = () => {
    const current = roles.value.find(item => item.id === role.id);
    if (!current) return;
    const records = roleMemories(current);
    if (!records.some(m => m.id === id)) return;
    if(action==='delete') blockHistoricalSources(current,records.find(m=>m.id===id)!);
    setRoleMemories(current, action === 'delete' ? records.filter(m => m.id !== id) :
      records.map(m => m.id !== id ? m : { ...m, ...(action === 'pin' ? { pinned: m.pinned !== true } : { enabled: m.enabled === false }), updatedAt: Date.now() }));
    void persist();
  };
  if (action === 'delete') confirmation('删除这条角色记忆？已配对设备会同步这项修改。', apply);
  else apply();
}
const scoreTarget = ref('');
function editScore(role: Role) {
  scoreTarget.value = role.id;
  scoreInput.value = role.affinityScore?.toString() ?? '';
  openDialog('affinity');
}
function storeScore() {
  const role = roles.value.find(person => person.id === scoreTarget.value);
  if (!world.value.affinityEnabled || !role || role.kind !== 'role') { closeDialog(); return; }
  const score = scoreInput.value.toString().trim();
  if (score && !validScore(Number(score))) { dialogError.value = '请输入 1 到 100 的整数。'; return; }
  role.affinityScore = score ? Number(score) : null;
  void persist(); closeDialog();
}
function onGlobalClick(event: MouseEvent) {
  if (!(event.target as HTMLElement).closest('[data-menu]')) { roomMenu.value = ''; messageMenu.value = ''; worldMenu.value = false; }
}
</script>

<template>
  <div v-if="!ready" class="boot">
    <span class="brand" aria-hidden="true"><img src="/favicon.png" alt="" class="brand-img" /></span>
    <h1>KivotosChat</h1>
    <p>{{ fatal || '正在打开本地工作区…' }}</p>
    <button v-if="fatal" class="button" @click="initialize">重试</button>
  </div>
  <div v-else class="app" @click="onGlobalClick">
    <nav class="rail" aria-label="主要导航">
      <button class="brand" title="KivotosChat" aria-label="返回消息" @click="navigate('messages')"><img src="/favicon.png" alt="KivotosChat" class="brand-img" /></button>
      <div class="rail-links">
        <button v-for="item in items" :key="item.id" :class="['rail-button', { active: page === item.id }]"
          :title="item.title" :aria-label="item.title" :aria-current="page === item.id ? 'page' : undefined" @click="navigate(item.id)">
          <component :is="item.icon" :size="22" /><span>{{ item.title }}</span>
        </button>
      </div>
      <div class="rail-bottom">
        <button class="rail-button" title="连接手机" aria-label="连接手机" @click="settings = 'data'; navigate('settings')"><Wifi v-if="syncLanConnected || syncRelayConnected" :size="22" color="#189872" aria-label="同步通道已连接"><title>同步通道已连接</title></Wifi><MessagesSquare v-else :size="22" /><span>{{syncLanConnected?(syncRelayConnected?"WiFi+服务器":"WiFi"):syncRelayConnected?"服务器":"连接手机"}}</span></button>
        <button :class="['rail-button', { active: page === 'settings' }]" title="设置" aria-label="设置" @click="navigate('settings')">
          <Settings2 :size="22" /><span>设置</span>
        </button>
        <button class="profile-button" title="我的资料" aria-label="我的资料" @click="openProfile"><Avatar :name="data.profile.name" :src="data.profile.avatar" size="small" /></button>
      </div>
    </nav>

    <aside v-if="page === 'messages' || page === 'contacts'" class="directory">
      <header class="directory-head">
        <div class="directory-title"><h1>{{ page === 'messages' ? '消息' : '联系人' }}</h1>
          <MentionInbox v-if="page==='messages'" :key="world.id" :work="data" @read="markMentions" @open="openOriginal"/>
          <button class="icon square" title="新建会话" aria-label="新建会话" @click="editRole()"><Plus :size="21" /></button></div>
        <details v-if="page==='contacts'" class="contact-imports"><summary>导入素材与角色</summary><StagePackImport/><RolePackImport :key="world.id" :world-id="world.id" :world-name="world.name" :save="addRolePack"/></details>
        <div class="world-control" data-menu>
          <button class="world-chip" :aria-expanded="worldMenu" @click="worldMenu = !worldMenu"><GitBranch :size="15" /><b>{{ world.name }}</b><ChevronDown :size="14" /></button>
          <div v-if="worldMenu" class="popup world-popup">
            <button v-for="item in data.worlds" :key="item.id" @click="setWorld(item.id)">{{ item.name }}<Check v-if="item.id === world.id" :size="16" /></button>
            <button @click="worldMenu = false; navigate('worlds')"><GitBranch :size="15" />管理世界线</button>
          </div>
        </div>
        <div v-if="page === 'messages'" class="mode-switch">
          <button v-for="lane in (['dialogue','story'] as Mode[])" :key="lane" :class="{ on: mode === lane }" :aria-pressed="mode === lane" @click="transferOpen=false;selectMode(lane)">
            <MessageCircle v-if="lane === 'dialogue'" :size="16" /><BookOpen v-else :size="16" />{{ modeLabel[lane] }}
          </button>
        </div>
        <label class="search"><Search :size="17" /><input ref="selectionBox" v-model="search" :placeholder="page === 'messages' ? '搜索会话或消息' : '搜索联系人'" /><kbd v-if="!search">Ctrl K</kbd>
          <button v-else class="icon" aria-label="清除搜索" @click="search = ''"><X :size="15" /></button></label>
      </header>
      <div class="directory-list"><button v-if="showTransfer" class="room-select transfer-contact" :aria-current="transferOpen ? 'page' : undefined" @click="openTransfer"><span class="transfer-avatar" aria-hidden="true"><FolderOpen :size="23"/></span><span class="room-label"><b>文件传输助手</b><small>{{transferItems[transferItems.length-1]?.text || transferItems[transferItems.length-1]?.file?.name || '在设备间传送文字与文件'}}</small></span></button>
        <template v-if="page === 'messages'">
          <button v-if="roomQuery" class="detail-row" @click="historyFilter = { query: search, lane: 'all', sender: 'all', favorites: false, proactive: false }; navigate('history')"><Search :size="16" />在本世界线查找原文<ChevronRight :size="16" /></button>
          <div v-for="role in displayRooms" :key="role.id" :class="['room', { chosen: !transferOpen && selected?.id === role.id }]">
            <button class="room-select" :aria-label="`打开${role.name}的聊天`" @click="transferOpen=false;selectConversation(role)">
              <Avatar :name="role.name" :src="role.avatar" :tone="role.tone" />
              <span class="room-label"><b>{{ role.name }}{{role.temporary?" · 临时":""}} <Users v-if="role.kind === 'group'" :size="13" /></b><small>{{ messagePreview(latest(role, mode)) }}</small></span>
              <span class="room-state"><time>{{ when(latest(role, mode)?.at || 0) }}</time><small v-if="unread(role)" class="unread">{{ Math.min(unread(role), 99) }}</small>
                <Pin v-else-if="role.pinned[mode]" :size="13" /><BellOff v-else-if="role.muted" :size="13" /></span>
            </button>
            <div class="room-tools" data-menu>
              <button class="icon room-more" :aria-label="`${role.name}的会话操作`" @click="roomMenu = roomMenu === role.id ? '' : role.id"><Ellipsis :size="18" /></button>
              <div v-if="roomMenu === role.id" class="popup">
                <button @click="togglePin(role)"><Pin :size="16" />{{ role.pinned[mode] ? '取消置顶' : '置顶' }}</button>
                <button @click="toggleMute(role)"><BellOff :size="16" />{{ role.muted ? '取消免打扰' : '免打扰' }}</button>
                <button @click="markRead(role); void persist(); roomMenu = ''"><Check :size="16" />标为已读</button>
                <button v-if="role.kind==='role'" @click="openTemporary(role.id)"><GitBranch :size="16"/>创建临时对话</button>
                <button @click="editRole(role); roomMenu = ''"><Pencil :size="16" />编辑角色</button>
                <button class="danger" @click="removeConversation(role)"><Trash2 :size="16" />删除会话</button>
              </div>
            </div>
          </div>
          <p v-if="!displayRooms.length && !showTransfer" class="list-empty">{{ search ? '没有找到会话' : '这个世界线还没有会话' }}</p>
        </template>
    <template v-else>
          <button v-for="role in directory" :key="role.id" :class="['contact-row', { chosen: contact?.id === role.id }]" @click="contactId = role.id">
            <Avatar :name="role.name" :src="role.avatar" :tone="role.tone" /><span class="room-label"><b>{{ role.name }}</b><small>{{ role.bio || (role.kind === 'group' ? `${role.members.length} 位成员` : '角色') }}</small></span><ChevronRight :size="16" />
          </button>
          <p v-if="!directory.length && !showTransfer" class="list-empty">{{ search ? '没有找到联系人' : '这个世界线还没有联系人' }}</p>
        </template>
      </div>
      <button class="directory-foot" @click="openProfile"><Avatar :name="data.profile.name" :src="data.profile.avatar" size="small" /><span>{{ data.profile.name }}</span><Pencil :size="14" /></button>
    </aside>

    <main v-if="page === 'messages' || (page==='settings' && settings==='plugins' && addons.extension && selected)" class="chat-pane" :class="{'script-background':page!=='messages'}">
      <template v-if="transferOpen && page==='messages'">
        <header class="chat-head"><span class="transfer-avatar" aria-hidden="true"><FolderOpen :size="23"/></span><div class="chat-title"><h2>文件传输助手</h2><p>我的设备</p></div><button class="icon square" title="清空传输记录" @click="confirmation('清空传输记录？已配对设备也会同步移除。',clearTransfer)"><Trash2/></button></header>
        <div class="transfer-feed" ref="transferList" role="log" aria-label="传输消息">
          <p v-if="!transferItems.length" class="hint">发一条消息，或选择要传到另一端的文件。</p>
          <div class="transfer-line" v-for="item in transferItems" :key="item.id">
            <div><small>{{when(item.at)}} · {{data.profile.name}}</small>
            <DeviceFileCard v-if="item.file" v-bind="deviceFiles?.cardProps(item.file)" :file="item.file" :tools="false" @action="deviceFiles?.handleCard(item.file!, $event)"/>
            <p v-else class="transfer-bubble">{{item.text}}</p></div><Avatar :name="data.profile.name" :src="data.profile.avatar" size="small"/>
          </div>
        </div>
        <form class="composer transfer-compose" @submit.prevent="sendTransfer"><button type="button" class="icon" title="选择文件或图片" @click="pickTransfer"><FolderOpen/></button><textarea v-model="transferText" maxlength="32000" aria-label="发送消息" placeholder="发消息…" @keydown.enter.exact="e=>{if(!e.isComposing){e.preventDefault();sendTransfer()}}"/><button class="icon square" aria-label="发送" :disabled="!transferText.trim()" type="submit"><Send/></button></form>
      </template><template v-else-if="selected">
        <header class="chat-head"> 
          <Avatar :name="selected.name" :src="selected.avatar" :tone="selected.tone" />
          <div class="chat-title"><h2>{{ selected.name }}{{selected.temporary?" · 临时":""}}</h2><p>{{ modeLabel[mode] }}<template v-if="provider"> · {{ provider.model }}</template></p></div>
          <NativeScriptSlots slot-name="header" :room="streamKey"/><div class="stage-launch"><button class="icon square" title="互动演出" aria-label="互动演出" :disabled="!ready" @click="enterStage()"><Clapperboard :size="21"/></button>
          <section v-if="stageCastOpen" class="stage-cast"><b>选择演出角色</b><button v-for="r in stageCast" :key="r.id" class="detail-row" @click="enterStage(r)"><Avatar :name="r.name" :src="r.avatar" size="small"/>{{r.name}}</button><small v-if="!stageCast.length">请先在会话资料中添加角色。</small><button class="quiet" @click="stageCastOpen=false">关闭</button></section></div>
          <StoryStage :workspace="data" :samples="stageSamples" :linked-phone="data.carryStoryContext" :guest-enabled="data.reviewSettings?.facts!==false && data.reviewSettings?.autoMemory!==false" v-if="stageRoom===selected.id && mode==='story'" :key="selected.id" :room="selected" :roles="roles" :world="world.name" :busy="!!generating[streamKey]" :reading="data.stageReading" :change-reading="saveStageReading" :run="performStage" :buffer-info="stageBufferInfo" :save="async()=>{await persist();if(saveError)throw Error(saveError)}" @close="stageRoom=''" @review="stageRoom='';openDialog('reviews')" @stop="role=>interrupted(role,'story')"/>
          <button v-if="mode === 'story'" class="icon square" :title="selected.freeWorld?'继续世界':'推进剧情'" :aria-label="selected.freeWorld?'继续世界':'推进剧情'" :disabled="!chatReady || !!generating[streamKey]" @click="requestTurn('advance')"><SkipForward :size="21" /></button>
          <button class="icon square" aria-label="删除楼层" title="删除楼层" :aria-pressed="pickingFloors" :disabled="!!generating[streamKey]" @click="pickingFloors=!pickingFloors;floorIds=[]"><Trash2 :size="20"/></button>
          <button class="icon square" aria-label="会话模型" title="会话模型" @click="openDialog('chatModel')"><Cpu :size="20"/></button>
          <button class="icon square" title="查看联系人资料" aria-label="查看联系人资料" @click="navigate('contacts')"><Users :size="20" /></button>
          <button class="icon square" title="本会话的文件助手" aria-label="本会话的文件助手" @click="assistantRoomId=selected.id;settings='assistant';settingsQuery='';navigate('settings')"><FolderOpen :size="20"/></button>
          <button class="icon square" title="会话设置" aria-label="会话设置" @click="editRole(selected)"><Settings2 :size="20" /></button>
        </header>
        <div v-if="offlineRole[selected.id] && usesRemote(selected)" class="reply-preview">聊天后端暂时离线。<button class="button" @click="selected.remoteBackend!.fallback=true;delete offlineRole[selected.id];void persist()">临时使用普通 API</button></div>
        <div v-if="strict && !selected.temporary && mode === 'story'" class="scene-banner">
          <ShieldCheck :size="18" /><span><b>严格世界线</b> · {{ world.scene?.place || '待确认场景' }}<template v-if="world.scene?.time"> · {{ world.scene.time }}</template></span>
          <button class="quiet" @click="openScene()">{{ world.scene ? '查看与编辑' : '确认场景' }}</button>
        </div>
        <div v-if="pickingFloors" class="conversation-filters"><b>已选 {{floorIds.length}} 条</b><button class="button danger" :disabled="!floorIds.length||!!generating[streamKey]" @click="removePicked">删除所选楼层</button><button class="quiet" @click="pickingFloors=false;floorIds=[]">取消</button></div>
        <div class="conversation-filters"><label class="search miniature"><Search :size="15" /><input v-model="searchMessages" placeholder="查找本会话消息" /></label>
          <GroupTurns v-if="selected.kind==='group' && !selected.freeWorld" ref="groupTurns" :key="streamKey" :can-run="chatReady" :job="generating[streamKey]" :draft="draft" :delivered="messages.length" :run="async()=>!!(await generate(selected!,mode,{free:true}))" :cancel="cancelGroupJob"/>
          <button v-if="readingHint?.key===streamKey" class="quiet" @click="revealMessage(readingHint.id);readingHint=undefined">上次读到</button>
          <button v-if="pendingReviews.length" class="button" @click="openDialog('reviews')">待确认 · {{ pendingReviews.length }}</button>
          <button :class="['quiet', { active: favoriteOnly }]" :aria-pressed="favoriteOnly" @click="favoriteOnly = !favoriteOnly"><Star :size="15" />收藏</button></div>
        <div ref="list" class="message-list" role="log" aria-label="聊天消息" @scroll="onThreadScroll">
          <div v-if="!selectedMessages.length" class="chat-empty"><BookOpen v-if="mode === 'story'" :size="35" /><MessageCircle v-else :size="35" />
            <h3>{{ searchMessages || favoriteOnly ? '没有符合的消息' : mode === 'story' ? '从现场开始' : '发一条手机消息' }}</h3>
            <p v-if="!(searchMessages || favoriteOnly)">{{ mode === 'story' ? '描述你看到的场景，或直接让角色推进剧情。' : '线上聊天、约见和日常问候都在这里。' }}</p></div>
          <template v-for="(row, index) in selectedMessages" :key="row.id">
            <p v-if="index === 0 || dateFormat.format(row.at) !== dateFormat.format(selectedMessages[index - 1]!.at)" class="date-divider">{{ dateFormat.format(row.at) }}</p>
            <article v-if="row.deviceFile && deviceFiles" :class="['message',{mine:row.mine}]" :data-message-id="row.id">
              <DeviceFileCard separate-answer v-bind="deviceFiles.cardProps(row.deviceFile)" @action="deviceFiles.handleCard(row.deviceFile!,$event)"/>
            </article>
            <article v-else-if="row.fileResult" class="message assistant-answer" :data-message-id="row.id">
              <Avatar :name="nameFor(row)" :src="memberAvatar(row,selected)" size="small"/><div class="message-body">
                <div class="message-meta"><b>{{nameFor(row)}}</b><time>{{timeFormat.format(row.at)}}</time></div>
                <div class="bubble"><small>{{row.fileResult.name}}</small><div>{{row.text}}</div></div>
              </div>
            </article>
            <article v-else :class="['message', { mine: row.mine, revoked: row.revoked, located: highlighted === row.id }]" :data-message-id="row.id">
              <Avatar :name="nameFor(row)" :src="row.mine ? data.profile.avatar : memberAvatar(row,selected)" size="small" />
              <input v-if="pickingFloors" v-model="floorIds" :value="row.id" type="checkbox" :aria-label="'选择楼层 '+row.text.slice(0,32)"/>
              <div class="message-content">
                <div class="message-meta"><span>{{ nameFor(row) }}</span><time>{{ when(row.at) }}</time>
                  <span v-if="row.proactive && !row.revoked">主动消息</span>
                  <Star v-if="row.favorite" :size="13" />
                  <div v-if="!row.revoked" data-menu class="message-tools">
                    <button class="icon" aria-label="消息操作" @click="messageMenu = messageMenu === row.id ? '' : row.id"><Ellipsis :size="17" /></button>
                    <div v-if="messageMenu === row.id" class="popup mini-popup">
                      <button v-if="latestReply?.id===row.id" :disabled="rewriting||!!generating[streamKey]" @click="beginRevision(row)"><Pencil :size="15"/>改写最新回复</button>
                      <button @click="messageAction(row, 'reply')"><Reply :size="15" />引用</button>
                      <button v-if="selected.kind==='group'" @click="startPrivate(selected,row)">带到成员私聊</button>
                      <button @click="messageAction(row, 'copy')"><Copy :size="15" />复制</button>
                      <button v-if="row.text.trim()" @click="messageMenu='';officeExport={title:nameFor(row)+'的消息',text:row.text}">导出 Office 副本</button>
                      <button :disabled="!!reviewing[streamKey]" @click="messageMenu='';void reviewTurn(selected,mode,row.id,true)"><Sparkles :size="15"/>分析至此的会话</button>
                      <button v-if="canMarkPlan(selected,row)" @click="openPlan(selected,row)">记录约定进展</button>
                      <button @click="messageAction(row, 'save')"><Star :size="15" />{{ row.favorite ? '取消收藏' : '收藏' }}</button>
                      <button v-if="mode==='story'" @click="messageMenu='';openWorldForm(selected,row)"><GitBranch :size="15"/>从这里分支</button>
                      <button v-if="row.mine" @click="messageAction(row, 'retry')"><Sparkles :size="15" />以此消息重新生成</button>
                      <button v-if="row.mine" class="danger" @click="messageAction(row, 'revoke')"><Trash2 :size="15" />撤回</button>
                    </div>
                  </div>
                </div>
                <button v-if="row.replyTo && !row.revoked && (row.mine || row.syncDetails?.detail==='chat-quote' || String(row.syncDetails?.detail??'').startsWith('interaction:') || String(row.syncDetails?.detail??'').startsWith('file-result:')) && quotedRows.has(row.replyTo)" class="quote-note"
                  title="跳到引用原文" @click="searchMessages = ''; favoriteOnly = false; void nextTick(() => revealMessage(row.replyTo!))">
                  <Reply :size="13" /><span>{{ nameFor(quotedRows.get(row.replyTo)!) }} · {{ messagePreview(quotedRows.get(row.replyTo)) }}</span>
                </button>
                <template v-if="addons.extension && !row.revoked"><RichFloor v-for="f in shownFrames(streamKey,row.id,row.text,'render_before')" :key="f.id" :card="f"/></template>
                <div v-if="row.photoKey && !row.revoked && row.text.trim()==='[表情]'" class="sticker-only">
                  <ChatPhoto :id="row.photoKey" sticker zoomable :collectible="!(data.stickers??[]).includes(row.photoKey)" :label="data.stickerNames?.[row.photoKey]" @collect="collectSticker" />
                </div>
                <div v-else-if="row.photoKey && row.syncDetails?.inlineSticker && !row.revoked" class="bubble sticker-message">{{row.text.slice(0,Number(row.syncDetails?.stickerOffset)||0)}}<ChatPhoto :id="row.photoKey" small zoomable :label="data.stickerNames?.[row.photoKey]"/>{{row.text.slice(Number(row.syncDetails?.stickerOffset)||0)}}</div>
                <div v-else-if="!row.revoked && addons.extension?.id==='tavern-helper' && hasMessageView(row.text)" class="bubble" style="min-width:min(420px,56vw)">
                  <button class="quiet" @click="openMessageView=openMessageView===row.id?'':row.id">{{openMessageView===row.id?'收起楼层界面':'打开楼层界面'}}</button>
                  <RichFloor v-if="openMessageView===row.id && row.syncDetails?.scriptFloorSource!==row.text && !installedFloor(row.text,selected.scriptCard)" :card="{title:'',html:floorHtml(row.text)}"/>
                  <ChatExtensionFrame v-else-if="openMessageView===row.id" :key="row.id+row.text" :extension="addons.extension" :records="extensionRecords" :provider="provider" :routes="data.providers" :script="messageViewScript(row.id)" :room="streamKey" :persona="selected.persona" :user="data.profile.name" :name="selected.name" :rows="extensionRows" :native-draft="draft" :edit-draft="editExtensionDraft" @submit-draft="v=>{if(v===draft)sendDraft()}" @draft="v=>draft=v" @send="extensionSend"/>
                  <details><summary>消息原文</summary>{{row.text}}</details>
                </div>
                <p v-else class="bubble">{{ row.revoked ? '消息已撤回' : addons.extension ? shownText(streamKey,row.id,row.text) : row.text }}</p>
                <template v-if="addons.extension && !row.revoked"><RichFloor v-for="f in shownFrames(streamKey,row.id,row.text,'render_after')" :key="f.id" :card="f"/></template>
                <div class="bubble-controls"><NativeScriptSlots v-if="!row.revoked" slot-name="message" :room="streamKey" :row="row.id"/><div v-if="addons.extension && !row.revoked && displayedActions(streamKey,row.id,row.text).length" class="script-bubble-actions">
                  <button v-for="action in displayedActions(streamKey,row.id,row.text)" :key="action.key" class="quiet" :disabled="action.disabled" @click="action.run">{{action.label}}</button>
                </div></div>
                <button class="quote-note" v-if="!row.revoked&&row.groupSource" @click="showGroupSource(selected,row.groupSource)">查看群消息来源</button>
                <details v-if="!row.revoked&&row.passages?.length" class="memory-entry">
                  <summary>本轮提供的资料 · {{row.passages.length}} 段</summary>
                  <p v-for="p in row.passages" :key="p.file+':'+p.start" class="multiline">{{p.name}} · 第 {{p.start+1}} 字符<br>{{p.text}}</p>
                </details>
                <div v-if="row.photoKey && !row.revoked && !row.syncDetails?.inlineSticker && row.text.trim()!=='[表情]'" :class="isStickerRow(row) ? 'sticker-followup' : 'photo-followup'">
                  <ChatPhoto :id="row.photoKey" :sticker="isStickerRow(row)" zoomable :collectible="!(data.stickers??[]).includes(row.photoKey)" :label="data.stickerNames?.[row.photoKey]" @collect="collectSticker" />
                </div>
              </div>
            </article>
          </template>
          <article v-if="recognition" class="message assistant-answer task-message" role="status">
            <Avatar :name="recognition.actorName || selected.name" :src="roles.find(r=>r.id===recognition?.actorId)?.avatar || selected.avatar" size="small" />
            <div class="message-body">
              <div class="message-meta"><b>{{ recognition.actorName || selected.name }}</b><time>{{ timeFormat.format(recognition.at) }}</time></div>
              <div class="bubble task-bubble">
                <p>正在识别是否需要为你制作文件…</p>
                <div class="action-row"><button class="button" @click="cancelRecognition(true)">取消识别，按普通聊天回复</button></div>
              </div>
            </div>
          </article>
          <article v-if="taskChoice" class="message assistant-answer task-message" aria-label="文件制作任务">
            <Avatar :name="taskChoice.actorName || selected.name" :src="roles.find(r=>r.id===taskChoice?.actorId)?.avatar || selected.avatar" size="small" />
            <div class="message-body">
              <div class="message-meta"><b>{{ taskChoice.actorName || selected.name }}</b><time>{{ timeFormat.format(taskChoice.at) }}</time></div>
              <section class="bubble task-confirm">
                <header class="task-card-head"><strong>文件制作任务</strong><small>{{ taskChoice.completed ? '已完成 · ' + taskChoice.completed.name : '输出 ' + taskChoice.format.toUpperCase() + ' · 电脑共享工作区' }}</small></header>
                <p v-if="!taskChoice.editing" class="task-prompt">{{ taskChoice.text }}</p>
                <textarea v-else v-model="taskChoice.text" aria-label="详细要求" rows="3" maxlength="8000" />
                <div v-if="!taskChoice.completed" class="action-row">
                  <button v-for="option in taskFormatOptions" :key="option.id" class="button" :aria-pressed="taskChoice.format===option.id" :disabled="taskChoice.working" @click="taskChoice.format=option.id">{{ option.label }}</button>
                </div>
                <small v-if="taskChoice.working && taskChoice.progress" role="status">{{ taskChoice.progress }}</small>
                <p v-if="taskChoice.issue" class="inline-error" role="alert">{{ taskChoice.issue }}</p>
                <div v-if="taskChoice.completed" class="action-row">
                  <button class="button primary" @click="openTaskOutput(taskChoice.completed, false)">打开文件</button>
                  <button class="button" @click="openTaskOutput(taskChoice.completed, true)">打开所在文件夹</button>
                  <button class="quiet" @click="copyTaskPath(taskChoice.completed)">复制路径</button>
                  <button class="quiet" @click="cancelRecognition(false, taskChoice.key)">关闭</button>
                </div>
                <div v-else class="action-row">
                  <button class="button primary" :disabled="taskChoice.working||!taskChoice.text.trim()" @click="confirmFileTask(false, taskChoice.key)">{{ taskChoice.working ? '正在生成…' : taskChoice.issue ? '重试生成' : '确认生成' }}</button>
                  <button class="button" :disabled="taskChoice.working" @click="confirmFileTask(true, taskChoice.key)">改为普通聊天回复</button>
                  <button class="quiet" :disabled="taskChoice.working" @click="taskChoice.editing=!taskChoice.editing">{{ taskChoice.editing ? '完成编辑' : '编辑详细要求' }}</button>
                  <button class="quiet" :disabled="taskChoice.working" @click="cancelRecognition(false, taskChoice.key)">取消</button>
                </div>
              </section>
            </div>
          </article>
          <div ref="bottom" class="bottom-anchor" />
        </div>
        <button v-if="!follow" class="jump icon square" aria-label="跳到最新消息" @click="scrollDown"><ArrowDown :size="20" /></button>
        <div class="composer">
          <div v-if="addons.extension && runningScripts.length" :style="runningScripts.some(s=>!s.consoleMode)?{maxHeight:'24vh',overflow:'auto'}:undefined">
            <NativeScriptSlots slot-name="composer" :room="streamKey"/>
            <ChatExtensionFrame v-for="s in runningScripts" :ref="el=>bindFrame(s.id,el)" :key="JSON.stringify([streamKey,s.id,s.content,(s as {companions?:unknown}).companions])" :extension="addons.extension" :records="extensionRecords" :provider="provider" :routes="data.providers" :script="s" :room="streamKey" :persona="selected.persona" :user="data.profile.name" :name="selected.name" :rows="extensionRows" :native-draft="draft" :edit-draft="editExtensionDraft" @submit-draft="v=>{if(v===draft)sendDraft()}" @draft="v=>draft=v" @send="extensionSend"/>
          </div>
          
          <div v-if="attachOrigin" class="reply-preview"><button class="quiet" @click="showGroupSource(selected,attachOrigin)">引用群消息 · 查看原文</button><button class="quiet" @click="clearOrigin">移除</button></div>
          <div class="composer-media"><button v-for="s in runningScripts.filter(s=>s.consoleMode)" :key="s.id" class="button" @click="scriptFrames.get(s.id)?.openConsole()">{{scriptFrames.get(s.id)?.runtimeButton??consoleButton(s)}}</button><ChatMedia :key="streamKey" :draft="data.photoDrafts?.[streamKey]" :stickers="data.stickers ?? []" :provider="provider"
            @emoji="insertEmoji" @attach="attachPhoto"
            :names="data.stickerNames" @rename="(id,label)=>{data.stickerNames??={};data.stickerNames[id]=label;void persist()}"
            @stickers="value => { data.stickers=value; void persist(); }" @caption="value => draft=(draft+' '+value).trim().slice(0,8000)" /><div id="device-sync-chat"></div></div>
          <div v-if="saveError" class="inline-error"><CircleAlert :size="16" />{{ saveError }}<button class="quiet" @click="persist()">重新保存</button></div>
          <LocalReplyReview :room="streamKey"/><div v-if="lastError[streamKey]" class="inline-error"><CircleAlert :size="16" />{{ lastError[streamKey] }}<button class="quiet" @click="requestTurn('redo',latest(selected,mode)?.mine?latest(selected,mode)?.id:undefined)">重试</button></div>
          <div v-if="generating[streamKey]" class="typing"><span /><span /><span />{{ chatPreview[generating[streamKey]] || (selected.name+"正在回复") }}<button class="quiet" @click="interrupted(selected, mode)">停止</button></div>
          <div v-if="replyTo" class="reply-preview"><Reply :size="14" /><span>{{ nameFor(replyTo) }} · {{ messagePreview(replyTo) }}</span><button class="icon" aria-label="取消引用" @click="replyTo = undefined"><X :size="15" /></button></div>
          <div class="draft-writing" @keydown.capture="mentionKey" @focusin="composerFocused=true" @focusout="composerFocused=false" :class="{'with-sticker':stickerDraft}">
            <StickerDraft v-if="stickerDraft" ref="mixedComposer" :key="streamKey" :id="stickerDraft.id" :text="draft" :offset="stickerDraft.offset??0" :label="data.stickerNames?.[stickerDraft.id]||'表情'"
              @caret="(start,end)=>caret={start,end}" @edit="editSticker" @remove="removeSticker" @send="sendDraft"/>
            <button v-if="stickerDraft" class="icon" aria-label="移除草稿表情" @click="removeSticker(draft,stickerDraft.offset??0)"><X :size="15"/></button>
          <textarea v-else ref="composer" v-model="draft" maxlength="8000" :placeholder="deviceFiles?.pendingFile ? '写下文件要求，或直接发送附件…' : mode === 'story' ? '写下现场的对白或行动…' : '发消息…'" @keydown="composerKey" @select="trackCaret" @focus="trackCaret" @click="trackCaret" @input="trackCaret" @keyup="trackCaret" />
            <div v-if="suggestions.length" class="mention-list" role="listbox" aria-label="提及成员">
              <button v-for="(p,index) in suggestions" type="button" role="option" :aria-selected="index===mentionIndex" :key="p.id" @pointerdown.prevent @click="insertMember(p)"><Avatar :src="p.avatar" :name="p.name" size="small"/>{{p.name}}</button>
            </div></div>

          <div class="composer-foot"><span v-if="chatReady">Enter 发送 · Shift + Enter 换行</span><button v-else class="quiet" @click="modelSettings"><Settings2 :size="16" />配置聊天模型</button>
            <ActorPicker v-if="selected.kind==='group'" mention label="点名成员" :people="mentionPeople" @pick="insertMember"/>
            <button class="button primary" title="发送" aria-label="发送" :disabled="sendingFile || !draft.trim() && !data.photoDrafts?.[streamKey] && !deviceFiles?.pendingFile" @click="sendDraft"><Send :size="18" /></button></div>
        </div>
      </template>
      <div v-else class="empty-hero">
        <div class="hero-art" aria-hidden="true"><span class="orbit o1" /><span class="orbit o2" /><span class="hero-icon"><img src="/favicon.png" alt="" class="hero-logo-img" /></span><span class="mini-dot" /></div>
        <p class="hero-product">KivotosChat</p><h2><s>I</s> We can fix that</h2>
        <p>{{ displayRooms.length ? '从左侧选择一个会话。' : '创建一个角色，或继续手机里的故事。' }}</p>
        <div class="hero-actions"><button class="button primary" @click="editRole()"><Plus :size="18" />新建角色</button>
          <button class="button" :disabled="backupBusy" @click="runBackup('android')"><FileUp :size="17" />导入手机备份</button></div>
        <button v-if="!roles.length" class="quiet demo" @click="createDemo">载入两个示例角色 <ChevronRight :size="15" /></button>
      </div>
    </main>

    <main v-if="page === 'chapters'" class="secondary standalone">
      <ChapterNotebook :key="world.id" :workspace="data" :commit="saveChapter" @original="openOriginal" />
    </main>
    <ActivityJournal v-else-if="page==='activity'" :entries="data.activity??[]" :worlds="data.worlds" @clear="data.activity=[]; void persist()" />
    <main v-else-if="page === 'history'" class="secondary standalone">
      <div class="section-wrap history-pane">
        <header class="page-head"><div><h1>消息记录</h1><p>{{ world.name }} · {{ historyMatches.length }} 条</p></div></header>
        <section class="content-card history-controls" aria-label="查找消息">
          <label class="search"><Search :size="17" /><input ref="historyBox" v-model="historyFilter.query" aria-label="搜索消息记录" placeholder="搜索原文、发言人或会话名" />
            <button v-if="historyFilter.query" class="icon" aria-label="清除关键词" @click="historyFilter.query = ''; historyBox?.focus()"><X :size="15" /></button></label>
          <div class="history-filters">
            <select v-model="historyFilter.lane" aria-label="消息模式"><option value="all">全部模式</option><option value="dialogue">手机对话</option><option value="story">剧情模式</option></select>
            <select v-model="historyFilter.sender" aria-label="发言人"><option value="all">所有人</option><option value="mine">我发的</option><option value="role">角色发的</option></select>
            <button class="button" :aria-pressed="historyFilter.favorites" @click="historyFilter.favorites = !historyFilter.favorites"><Star :size="15" />收藏</button>
            <button class="button" :aria-pressed="historyFilter.proactive" @click="historyFilter.proactive = !historyFilter.proactive"><MessageCircle :size="15" />主动消息</button>
          </div>
        </section>
        <section class="content-card" aria-label="搜索结果">
          <p v-if="!historyMatches.length" class="hint">没有符合条件的消息。</p>
          <div v-for="{ role, message } in historyMatches.slice(0, historyLimit)" :key="role.id + '/' + message.id" class="history-row">
            <button class="history-hit" @click="openOriginal(role, message)"><Avatar :name="role.name" :src="role.avatar" size="small" />
              <span><b>{{ role.name }}</b><small>{{ modeLabel[message.mode] }} · {{ when(message.at, true) }}</small>
                <span>{{ message.mine ? data.profile.name : message.speaker || role.name }} · {{ searchExcerpt(message.text) }}</span></span></button>
            <button class="icon" :aria-label="message.favorite ? '取消收藏' : '收藏消息'" :aria-pressed="!!message.favorite" @click="message.favorite = !message.favorite; void persist()"><Star :size="17" /></button>
          </div>
          <button v-if="historyLimit < historyMatches.length" class="quiet" @click="historyLimit += 40">显示更多</button>
        </section>
      </div>
    </main>
    <main v-else-if="page === 'contacts'" class="secondary">
      <div v-if="contact" class="section-wrap">
        <div class="profile-cover" :data-palette="contact.palette"><div v-if="contact.coverKey" class="custom-cover"><ChatPhoto :id="contact.coverKey"/></div><div><Avatar :name="contact.name" :src="contact.avatar" :tone="contact.tone" size="profile" />
            <h2>{{ contact.name }}</h2><p>{{ contact.signature || (contact.kind === 'group' ? `${contact.members.length} 位成员` : '角色资料') }}</p></div>
          <button class="button" @click="editRole(contact)"><Pencil :size="17" />编辑资料</button></div>
        <div class="profile-actions"><button class="button" @click="openRolePosts(contact)"><Cloud :size="18" />动态</button>
          <button class="button primary" @click="openRoom(contact)"><MessageCircle :size="18" />发消息</button></div>
        <section v-if="contact.bio" class="content-card"><h3>简介</h3><p class="multiline">{{ contact.bio }}</p></section>
        <section v-if="world.affinityEnabled && contact.kind === 'role'" class="content-card">
          <button class="detail-row" @click="editScore(contact)"><Heart :size="17" />对我的好感<span>{{ validScore(contact.affinityScore) ? contact.affinityScore + ' / 100 · ' + affinityLevel(contact.affinityScore) : '未评分' }}</span><ChevronRight :size="16" /></button>
          <button class="quiet" @click="analyzeLatest(contact,true)">依据近期互动估算</button>
        </section>

        <section class="content-card"><h3>{{contact.kind==='group'?'群成员':'角色卡文件'}}</h3>
          <button v-if="contact.kind === 'role'" class="quiet" @click="exportCard(contact)"><ArrowDownToLine :size="16" />导出 JSON 角色卡</button>
          <p v-if="contact.kind === 'group'" class="multiline">{{ contact.members.map(roleName).join('、') }}</p></section>
        <section class="content-card" v-if="contact.kind === 'role'">
          <div class="section-heading"><h3>关系环</h3><button class="quiet" @click="openRelation(contact)"><Plus :size="17" />编辑关系</button></div>
          <div class="relation-ring" role="group" :aria-label="`${contact.name}的关系环`">
            <div class="ring-center"><Avatar :name="contact.name" :src="contact.avatar" /><b>{{ contact.name }}</b></div>
            <template v-for="node in ring" :key="node.id">
              <span class="ring-edge" :style="{ transform: `rotate(${node.angle}deg)` }" />
              <button class="ring-link" :style="{ left: ((node.x + 50) / 2) + '%', top: ((node.y + 50) / 2) + '%' }"
                :aria-label="`编辑与${roleName(node.id)}的关系`" @click="openRelation(contact, node.id)">{{ node.label }}</button>
              <button class="ring-person" :style="{ left: node.x + '%', top: node.y + '%' }"
                @click="node.id === 'local-user' ? openRelation(contact) : contactId = node.id">
                <Avatar :name="roleName(node.id)" :src="roleAvatar(node.id)" size="small" /><span>{{ roleName(node.id) }}</span>
              </button>
            </template>
          </div>
          <button v-if="!relationships.some(row => row.to === 'local-user' || row.from === 'local-user')" class="detail-row" @click="openRelation(contact)"><Users :size="17" />与我的关系<span>未设置</span><ChevronRight :size="16" /></button>
          <button v-for="edge in relationships" :key="edge.from + edge.to" class="detail-row" @click="openRelation(contact, edge.from === contact.id ? edge.to : edge.from)">
            <Users :size="17" />{{ roleName(edge.from === contact.id ? edge.to : edge.from) }}<span>{{ edge.label }}</span><ChevronRight :size="16" /></button>
        </section>
        <section class="content-card"><div class="section-heading"><h3>角色记忆</h3><button class="icon" title="清除本角色上下文与记忆" aria-label="清除本角色上下文与记忆" @click="resetRoleHistory(contact)"><Trash2 :size="17"/></button><button class="quiet" @click="memoryProfileId=contact.id">查看当前记忆</button><button class="quiet" @click="editMemory(contact)"><Plus :size="16" />添加记忆</button></div>
          <RoleMemoryReader :linked-phone="data.carryStoryContext" :rooms="roles" :guest-enabled="data.reviewSettings?.facts!==false && data.reviewSettings?.autoMemory!==false" v-if="memoryProfileId===contact.id" :key="contact.id" :actors="[contact]" :initial="contact.id" :world="world.name" @close="memoryProfileId=''"/>
          <details v-if="contactMemories.length"><summary>预览近期会话召回</summary>
            <p v-for="row in recalledMemories(contact,contact.messages.filter(m=>!m.revoked).slice(-4).map(m=>m.text).join('\n'),roles)" :key="row.memory.id">{{row.memory.topic}} · {{row.reason}}</p>
          </details>
          <p v-if="!contactMemories.length" class="hint">{{contact.reviews?.filter(r=>r.kind==='memory').length ? '有待确认的记忆，打开会话待确认即可查看。':'尚无已保存记忆'}}</p>
          <small v-if="memoryStatus[contact.id]" class="hint">{{memoryStatus[contact.id]}}</small><button v-if="contact.messages.length" class="quiet" @click="settings='rebuild';navigate('settings')">从已有聊天整理记忆</button>
          <details v-for="entry in contactMemories" :key="entry.id" class="memory-entry">
            <summary>{{ entry.topic || '记忆' }}<small>{{ entry.pinned ? '置顶' : '' }} {{ entry.enabled === false ? '已停用' : '' }}</small></summary>
            <p class="multiline">{{ entry.text }}</p>
            <button v-if="Array.isArray(entry.sourceIds) && entry.sourceIds.length" class="quiet" @click="showEvidence(contact,entry)">查看来源</button>
            <div class="history-filters"><button class="quiet" @click="editMemory(contact, entry)">编辑记忆</button>
              <button class="quiet" @click="changeMemory(contact, entry.id, 'pin')">{{ entry.pinned ? '取消置顶' : '置顶' }}</button>
              <button class="quiet" @click="changeMemory(contact, entry.id, 'enable')">{{ entry.enabled === false ? '启用' : '停用' }}</button>
              <button class="quiet danger" @click="changeMemory(contact, entry.id, 'delete')">删除</button></div>
          </details></section>
      </div>
      <div v-else class="empty-hero"><Users :size="45" /><h2>联系人</h2><button class="button primary" @click="editRole()"><Plus :size="18" />新建角色</button></div>
    </main>

    <main v-else-if="page === 'worlds'" class="secondary standalone">
      <div class="section-wrap">
        <header class="page-head"><div><h1>世界线</h1><p>当前 · {{ world.name }}</p></div><button class="button primary" @click="openWorldForm()"><Plus :size="18" />新建世界线</button></header>
        <div class="world-grid">
          <button v-for="item in data.worlds" :key="item.id" :class="['world-tile', { active: world.id === item.id }]" @click="setWorld(item.id)">
            <span class="tile-icon"><GitBranch :size="21" /></span><strong>{{ item.name }}</strong>
            <span>{{ item.parent ? '源自 ' + (data.worlds.find(row => row.id === item.parent)?.name ?? '已导入世界线') : '主世界线' }}</span>
            <span>{{ data.conversations.filter(role => role.world === item.id).length }} 个会话</span><Check v-if="world.id === item.id" :size="18" class="world-check" />
          </button>
        </div>
        <section class="content-card">
          <div class="section-heading"><h3><ShieldCheck :size="19" />场景与连续性</h3>
            <button v-if="strict" class="button" @click="openScene()">{{ world.scene ? '确认新场景' : '建立场景' }}</button></div>
          <label v-if="world.id !== 'base'" class="toggle-line"><input type="checkbox" :checked="strict" @change="changeStrict(($event.target as HTMLInputElement).checked)" />严格世界线</label>
          <p v-else class="hint">「本」使用自由剧情。严格连续性可在分支中开启。</p>
          <div v-if="strict && world.scene" class="scene-summary">
            <dl><div><dt>地点</dt><dd>{{ world.scene.place }}</dd></div><div><dt>时间</dt><dd>{{ world.scene.time || '未注明' }}</dd></div>
              <div><dt>在场</dt><dd>{{ world.scene.cast.map(roleName).join('、') || '待确认' }}</dd></div></dl>
            <p v-if="world.scene.facts" class="multiline">{{ world.scene.facts }}</p>
          </div>
          <div v-if="world.sceneEvents?.length" class="scene-history">
            <details v-for="event in world.sceneEvents.slice().reverse()" :key="event.id">
              <summary>{{ event.after.place }}<template v-if="event.after.time"> · {{ event.after.time }}</template> · {{ event.after.cast.map(roleName).join('、') }}</summary>
              <p v-if="event.transition" class="multiline">{{ event.transition }}</p>
              <p v-if="event.after.facts" class="multiline">{{ event.after.facts }}</p>
              <button class="button" @click="openEventBranch(event.id)"><GitBranch :size="16"/>从这个事件分支</button>
            </details>
          </div>
        </section>
        <section class="content-card">
          <label class="toggle-line"><input type="checkbox" v-model="world.affinityEnabled" @change="persist()" />量化好感</label>
          <p class="hint">开启后，可在本世界线的角色资料中评分，并在与该角色聊天时作为语气参考。</p>
        </section>
        <WorldBook :world="world" @save="world.lore=$event;void persist()" />
        <ReferenceLibrary :world="world" :roles="roles" @save="world.library=$event;void persist()" />
        <section class="content-card">
          <div class="section-heading"><h3><BookOpen :size="19" />剧情时间线</h3><span class="hint">{{ world.name }}</span></div>
          <p v-if="!worldEvents.length" class="hint">当前世界线还没有剧情消息。</p>
          <button v-for="event in worldEvents" :key="event.role.id + '/' + event.id" class="timeline-item" @click="openOriginal(event.role, event)">
            <span class="timeline-dot" /><span><b>{{ event.owner }} · {{ event.mine ? data.profile.name : event.speaker || event.owner }}</b>
              <small>{{ event.text }}</small></span><time>{{ when(event.at, true) }}</time><ChevronRight :size="16" /></button>
        </section>
      </div>
    </main>

    <main v-else-if="page === 'moments'" class="secondary standalone">
      <div class="section-wrap feed">
        <header class="page-head"><div><h1>{{ postFilter ? roleName(postFilter) + '的动态' : '动态' }}</h1><p>世界线 · {{ world.name }}</p></div>
          <button v-if="postFilter" class="button" @click="postFilter = ''">查看全部动态</button>
          <button v-else class="button primary" @click="openPost()"><Plus :size="18" />发布动态</button></header>
        <button class="quiet" @click="settings='appearance';navigate('settings')"><Settings2 :size="15"/>自动动态与互动设置</button>
        <button class="quiet" :aria-pressed="savedPostsOnly" @click="savedPostsOnly=!savedPostsOnly"><Star :size="15"/>{{savedPostsOnly?'显示全部动态':'仅看收藏'}}</button>
        <section v-if="!postList.length" class="content-card feed-empty"><Cloud :size="38" /><h3>{{ savedPostsOnly ? '还没有收藏的动态' : '还没有动态' }}</h3><button v-if="!postFilter && !savedPostsOnly" class="quiet" @click="openPost()">分享第一条</button></section>
        <article v-for="post in postList" :key="post.author + post.id" class="content-card post">
          <header><Avatar :name="roleName(post.author)" :src="roleAvatar(post.author)" /><div><b>{{ roleName(post.author) }}</b><time>{{ when(post.at, true) }}</time></div>
            <button class="icon" aria-label="删除动态" @click="confirmation('删除这条动态？', () => { data.posts = data.posts.filter(item => item.id !== post.id || item.author !== post.author || item.world !== post.world); void persist(); })"><Trash2 :size="17" /></button>
          </header>
          <p v-if="!post.photoKey||post.text!=='[图片动态]'" class="multiline">{{ post.text }}</p>
          <ChatPhoto v-if="post.photoKey" :id="post.photoKey"/>
          <div class="post-actions"><button :class="['quiet', { active: post.liked }]" :aria-pressed="post.liked" @click="toggleLike(post)"><Heart :size="17" :fill="post.liked ? 'currentColor' : 'none'" />{{ post.liked ? '已赞' : '赞' }}</button>
            <button class="quiet" @click="replyOnPost(post)"><MessageCircle :size="17" />评论</button>
            <button class="quiet" :aria-pressed="!!post.saved" @click="post.saved=!post.saved;void persist()"><Star :size="16"/>{{post.saved?'已收藏':'收藏'}}</button>
            <button class="quiet" @click="editPost(post)"><Pencil :size="16"/>编辑</button></div>
          <p v-if="post.liked || Object.keys(post.roleLikes || {}).length" class="hint">{{ [...(post.liked?[data.profile.name]:[]),...Object.values(post.roleLikes || {})].join('、') }} 赞了</p>
          <div v-if="post.comments.length" class="comments"><button class="quiet post-reply" v-for="{line,target} in commentsWithTargets(post)" :key="line.id" @click="replyOnPost(post,line.id)">
            <Avatar v-if="line.author" :name="commentName(line)" :src="roleAvatar(line.author)" size="small"/><b>{{ commentName(line) }}</b>
            <template v-if="target"> 回复 <Avatar v-if="target.author" :name="commentName(target)" :src="roleAvatar(target.author)" size="small"/><b>{{commentName(target)}}</b></template>：{{ line.text }}</button></div>
          <form class="comment-form" @submit.prevent="submitComment(post)">
            <Avatar :name="data.profile.name" :src="data.profile.avatar" size="small"/>
            <input :id="'comment-'+postKey(post)" :value="commentId===postKey(post)?comment:''" maxlength="400"
              @focus="commentId!==postKey(post) && replyOnPost(post)" @input="comment=($event.target as HTMLInputElement).value"
              :placeholder="commentId===postKey(post) && commentTarget ? '回复 '+(post.comments.find(c=>c.id===commentTarget)?.name || '') : '说点什么吧…'" />
            <button v-if="commentId===postKey(post)" class="button primary" :disabled="!comment.trim()">发布</button></form>
        </article>
      </div>
    </main>

    <LocalFiles @workspace-folder="navigate('settings');settings='assistant'" @studies="turns=>{const merged=[...new Map([...(world.studyTurns??[]),...turns].map(t=>[t.id,t])).values()];if(JSON.stringify(merged)!==JSON.stringify(world.studyTurns??[])){world.studyTurns=merged;void persist();}}" :seed="batchSeed" @consume="batchSeed=''" v-else-if="page === 'files'" :key="world.id" :provider="defaultModel" :workspace="data" @sources="world.library=$event;void persist()" @activity="recordFile" />

    <main v-else-if="page==='settings'" class="secondary standalone">
      <div class="section-wrap">
        <header class="page-head"><div><h1>设置</h1><p>KivotosChat Desktop · {{ appVersion }}</p></div></header>
        <label class="search"><Search :size="16"/><input v-model="settingsQuery" type="search" aria-label="搜索设置" placeholder="搜索设置"/></label>
        <div v-if="settingsQuery.trim()" class="content-card"><p v-if="!settingsHits.length" class="hint">没有匹配的设置</p><button v-for="row in settingsHits" :key="row[0]" class="detail-row" @click="jumpSetting(row)">{{row[0]}}<ChevronRight :size="16"/></button></div>
        <div class="settings-tabs" aria-label="设置分类">
          <button :class="{ active: settings === 'model' }" @click="settings = 'model'"><Sparkles :size="18" />模型与 API</button>
          <button :class="{ active: settings === 'appearance' }" @click="settings = 'appearance'"><Sun :size="18" />外观与聊天</button>
          <button :class="{ active: settings === 'data' }" @click="settings = 'data'"><Cloud :size="18" />设备与数据</button>
          <button :class="{active:settings==='assistant'}" @click="settings='assistant'"><FolderOpen :size="18"/>助手与后端</button>
          <button :class="{active:settings==='memory'||settings==='rebuild'}" @click="settings='memory'"><Heart :size="18"/>角色记忆</button>
          <button :class="{active:settings==='lore'}" @click="settings='lore'"><BookOpen :size="18"/>角色世界书</button>
          <button :class="{active:settings==='plugins'}" @click="settings='plugins'"><Settings2 :size="18"/>插件</button>
          <button :class="{active:settings==='records'}" @click="settings='records'"><FileText :size="18"/>记录</button>
        </div>
        <div v-if="settings==='memory'||settings==='rebuild'" class="content-card memory-entry-points" aria-label="角色记忆">
          <button class="detail-row" aria-label="查看角色记忆与上下文" @click="inspectorOwner='';settings='memory'"><span><b>查看角色记忆与上下文</b><small>选择角色，查看记忆和模型请求</small></span><ChevronRight :size="16"/></button>
          <button class="detail-row" @click="settings='rebuild'"><span><b>AI 重新整理角色记忆</b><small>从所选角色的旧聊天补记</small></span><ChevronRight :size="16"/></button>
        </div>
        <template v-if="settings==='plugins'"><nav class="theme-buttons" aria-label="插件类型"><button v-for="tab in (['scripts','requests'] as const)" :key="tab" class="button" :class="{primary:pluginSection===tab}" :aria-pressed="pluginSection===tab" @click="pluginSection=tab">{{tab==='scripts'?'酒馆助手与脚本':'请求插件'}}</button></nav><div v-if="!selected && addons.extension" class="global-script-panels"><ChatExtensionFrame v-for="s in runningScripts" :key="JSON.stringify([s.id,s.content,(s as {companions?:unknown}).companions])" :extension="addons.extension" :records="extensionRecords" :provider="provider" :routes="data.providers" :script="s" room="settings:global" persona="" :user="data.profile.name" name="" :rows="[]" native-draft="" :edit-draft="()=>''"/></div><LocalReplyReview v-if="pluginSection==='scripts'" :room="streamKey" settings/><ChatExtensionSettings v-if="pluginSection==='scripts'"/></template>
        <RequestPlugins v-if="settings==='plugins' && pluginSection==='requests'"/>
        <section v-else-if="settings==='records'" class="content-card"><h3>记录</h3>
          <button class="detail-row" @click="navigate('history')">消息记录<ChevronRight :size="16"/></button>
          <button class="detail-row" @click="navigate('activity')">活动记录<ChevronRight :size="16"/></button><RawInspector/><RoleRecords :workspace="data" @export="exportCard" @copy="copyRecord" @open="r=>{selectWorld(r.world);openRoom(r)}"/></section>
        <section v-else-if="settings==='lore'" class="content-card"><h3>角色与群聊世界书</h3>
          <template v-if="assistantRoom"><ActorPicker label="选择角色或群聊" :people="roles" :value="assistantRoom.id" @pick="r=>assistantRoomId=r.id"/>
          <label class="toggle-line"><input type="checkbox" :checked="assistantRoom.loreEnabled!==false" @change="assistantRoom.loreEnabled=($event.target as HTMLInputElement).checked;void persist()">本会话引用世界书（共享和专属条目）</label>
          <WorldBook :world="world" :referencing="assistantRoom.loreEnabled!==false" @save="world.lore=$event;void persist()"/>
          <WorldBook :world="assistantRoom" :referencing="assistantRoom.loreEnabled!==false" local @save="assistantRoom.lore=$event;void persist()"/>
          <button v-if="assistantRoom.lore?.length" class="button" @click="shareRoomBook">共享本书到当前世界线</button></template><p v-else>当前世界线还没有会话。</p></section>
        <section v-else-if="settings === 'model'" class="content-card">
          <div class="section-heading"><h3>聊天模型</h3><button class="button primary" @click="editProvider()"><Plus :size="17" />添加配置</button></div>
          <p v-if="!data.providers.length" class="hint">添加 OpenAI 兼容接口，即可开始和角色聊天。</p>
          <div v-for="row in data.providers" :key="row.id" class="model-row">
            <div class="tile-icon"><Sparkles :size="20" /></div><div class="model-label"><b>{{ row.name }}</b><small>{{ row.model }} · {{ row.base }}</small></div>
            <span v-if="data.defaultProvider === row.id" class="status-pill">默认</span>
            <button v-else class="quiet" @click="data.defaultProvider = row.id; void persist()">设为默认</button>
            <button class="icon" title="编辑配置" aria-label="编辑配置" @click="editProvider(row)"><Pencil :size="17" /></button>
            <button class="icon danger" title="删除配置" aria-label="删除配置" @click="removeProvider(row)"><Trash2 :size="17" /></button>
          </div>
        </section>
        <RoleContextInspector v-else-if="settings === 'memory'" :key="inspectorOwner" :initial="inspectorOwner" @reset="resetRoleHistory" :work="data" :snapshots="promptSnapshots"/>
        <HistoryRebuildPanel v-else-if="settings === 'rebuild'" :work="data" :running="historyRunning" :run-flash="historyFlash" :run-source="historySource" :run-limit="historyRange" :progress="historyProgress" @start="rebuildHistory" @stop="stopHistoryRebuild" @resume="resumeHistory" @inspect="id=>{inspectorOwner=id;settings='memory'}"/>
        <template v-else-if="settings === 'appearance'">
          <CompanionSettings :work="data" :status="companionStatus" :fork="forkCompanionRoom" @save="cfg=>{const before=commonPrefs(data);data.companion=cfg;trackPrefChanges(data,before);void persist()}" @persist="persist()"/>
          <section class="content-card"><div class="section-heading"><h3>外观</h3></div>
            <div class="theme-buttons"><button v-for="theme in (['system','light','dark'] as const)" :key="theme" :class="['button', { primary: data.theme === theme }]"
              @click="data.theme = theme; data.sharedPrefKeys=[...new Set([...(data.sharedPrefKeys??[]),'theme'])];void persist()"><Moon v-if="theme === 'dark'" :size="17" /><Sun v-else :size="17" />{{ theme === 'system' ? '跟随系统' : theme === 'light' ? '浅色' : '深色' }}</button></div>
          </section>
          <section class="content-card"><h3>剧情承接</h3><label class="toggle-line"><input v-model="data.carryStoryContext" type="checkbox" @change="data.sharedPrefKeys=[...new Set([...(data.sharedPrefKeys??[]),'linked'])];persist()" />推进剧情时读取同一角色的近期手机消息</label></section>
          <section class="content-card"><h3>会话分析</h3>
            <label class="toggle-line"><input type="checkbox" :checked="data.reviewSettings?.compactContext!==false" @change="toggleAnalysis('compactContext',($event.target as HTMLInputElement).checked)">长对话自动摘录较早消息</label>
            <label class="toggle-line"><input type="checkbox" :checked="data.reviewSettings?.compactMemory!==false" @change="toggleAnalysis('compactMemory',($event.target as HTMLInputElement).checked)">自动精简本轮引用的长记忆</label>
            <label class="toggle-line"><input type="checkbox" :checked="data.reviewSettings?.facts!==false" @change="toggleAnalysis('facts',($event.target as HTMLInputElement).checked)">回复后分析记忆、关系与严格场景</label>
            <label class="toggle-line"><input type="checkbox" :checked="data.reviewSettings?.autoMemory!==false" @change="toggleAnalysis('autoMemory',($event.target as HTMLInputElement).checked)">自动保存有原文依据的记忆</label>
            <label class="toggle-line"><input type="checkbox" :checked="data.reviewSettings?.mode!==false" @change="toggleAnalysis('mode',($event.target as HTMLInputElement).checked)">建议切换手机对话或现场剧情</label>
          </section>
          <section class="content-card"><h3>通知</h3><label class="toggle-line"><input v-model="data.desktopNotifications" type="checkbox" @change="persist()" />窗口在后台时显示角色和最新消息</label></section>
          <section class="content-card"><button class="detail-row" @click="openProfile"><Avatar :name="data.profile.name" :src="data.profile.avatar" size="small" />我的资料<span>{{ data.profile.name }}</span><ChevronRight :size="17" /></button></section>
        </template>
        <template v-else>
          <AssistantCenter
            v-if="settings==='assistant'"
            :workspace="data"
            :rooms="rooms"
            :room="assistantRoom"
            :initial-wifi-kind="adapterPage"
            @pick-room="id=>assistantRoomId=id"
            @persist="void persist()"
            @set-task-recognition="setTaskRecognition"
            @goto-settings="tab=>settings=tab"
            @notify="notify"
          />
          <div id="device-sync-panel"></div>
        </template>
      </div>
    </main>
  </div>

  <div id="device-sync-parking" hidden></div>
  <Teleport v-if="ready" defer :to="page === 'messages' && selected && !transferOpen ? '#device-sync-chat' :
    page === 'settings' && (settings === 'data'||settings==='assistant') ? '#device-sync-panel' : '#device-sync-parking'">
    <DeviceSyncSettings :assistant-owner="assistantRoom?.id" ref="deviceFiles" @discuss="file=>postAttachment(file).catch(e=>notify(String(e)))" :assistant-page="page==='settings' && settings==='assistant'" :workspace="data" :chat-busy="sendingFile || Object.keys(generating).length>0 || Object.values(taskChoices).some(t=>t.working)" :commit="applySyncedWorkspace"
      @phone-connected="notify('手机已通过本地网络连接，正在同步')"
      :editor="page === 'settings' && (settings === 'data'||settings==='assistant')" :chat="page === 'messages' && !!selected && !transferOpen"
      :room="selected?.id ?? ''" :mode="mode">
      <template #backup>
          <div class="section-heading"><h3>本地工作区</h3><span class="status-pill">此电脑</span></div>
          <p class="hint">可从手机导出的聊天备份导入文本、角色和世界线。</p>
          <button class="detail-row" :disabled="backupBusy" @click="runBackup('android')"><FileUp :size="19" />导入 Android 聊天备份<ChevronRight :size="17" /></button>
          <button class="detail-row" :disabled="backupBusy" @click="runBackup('save')"><ArrowDownToLine :size="19" />备份桌面工作区<ChevronRight :size="17" /></button>
          <button class="detail-row" :disabled="backupBusy" @click="confirmation('选择备份后会替换当前工作区。模型密钥需要重新填写。', () => runBackup('restore'))"><FileUp :size="19" />恢复桌面工作区<ChevronRight :size="17" /></button>
          <p class="hint">桌面备份包含工作区和模型配置，API 密钥由 Windows 单独保存。</p>
      </template>
    </DeviceSyncSettings>
  </Teleport>

  <div v-if="toast" class="toast" role="status">{{ toast }}</div>
  <div v-if="saveError && page !== 'messages'" class="toast error" role="alert">{{ saveError }}<button class="quiet" @click="persist()">重新保存</button></div>


  <dialog ref="dialog" class="dialog" @cancel.prevent="closeDialog">
    <div v-if="modal" class="dialog-content">
      <header><h2>{{ ({ chatModel:'本会话的模型',rewrite:'改写最新回复',wire:'最终发送 RAW',groupPrivate:'带到成员私聊',reviews:'会话待确认',role: '会话资料', world: '新建世界线', scene: '确认剧情场景', profile: '我的资料', provider: '模型配置', relation: '编辑关系', affinity: '角色好感', memory: '角色记忆', post: '发布动态', confirm: '请确认' } as Record<string,string>)[modal] }}</h2>
        <button class="icon square" aria-label="关闭" :disabled="busy" @click="closeDialog"><X :size="20" /></button></header>
      <div v-if="dialogError" class="inline-error" role="alert"><CircleAlert :size="16" />{{ dialogError }}</div>
      <section v-if="modal==='chatModel' && selected">
        <label>聊天模型<select v-model="selected.provider" @change="delete selected.remoteBackend;delete offlineRole[selected.id];void persist()"><option value="">默认模型</option><option v-for="p in data.providers" :value="p.id" :key="p.id">{{p.name}} · {{p.model}}</option></select></label>

      </section>
      <RawInspector v-else-if="modal==='wire'" readonly-view/>
      <form v-else-if="modal==='rewrite'" @submit.prevent="reviseFloor">
        <label>改写模型<select v-model="revisionModel"><option value="">默认模型</option><option v-for="p in data.providers" :key="p.id" :value="p.id">{{p.name}} · {{p.model}}</option></select></label>
        <label>修改意见<textarea v-model="revisionAdvice" maxlength="2000" rows="4" required/></label>
        <button class="button primary" :disabled="rewriting||!revisionAdvice.trim()">{{rewriting?'正在改写…':'按建议改写'}}</button>
      </form>
      <form v-else-if="modal === 'role'" @submit.prevent="cardPages.length?storeCards():storeRole()">
        <nav v-if="cardPages.length" class="batch-nav" aria-label="角色卡分页">
          <button type="button" class="icon" :disabled="writingCards||cardPage===0" aria-label="上一张" @click="showCardPage(cardPage-1)"><ChevronLeft/></button>
          <strong>{{cardPage+1}} / {{cardPages.length}}</strong>
          <button type="button" class="icon" :disabled="writingCards||cardPage===cardPages.length-1" aria-label="下一张" @click="showCardPage(cardPage+1)"><ChevronRight/></button>
          <input v-if="cardPages.length>=10" aria-label="按角色名或页码跳转" placeholder="角色名或页码" @keydown.enter.prevent="e=>{const q=(e.target as HTMLInputElement).value.trim();if(q)showCardPage(/^\d+$/.test(q)?Number(q)-1:cardPages.findIndex(p=>p.role.name.includes(q)))}" @change="e=>{const q=(e.target as HTMLInputElement).value.trim();if(q)showCardPage(/^\d+$/.test(q)?Number(q)-1:cardPages.findIndex(p=>p.role.name.includes(q)))}"/>
          <template v-if="cardPages.some(p=>roles.some(r=>r.name===p.role.name))"><small>已存在同名角色</small><button type="button" :disabled="writingCards" @click="cardPages=cardPages.filter(p=>!roles.some(r=>r.name===p.role.name));cardPages.length?showCardPage(0):closeDialog()">跳过全部已存在</button></template><span>{{cardPages[cardPage]?.file}}</span><button type="button" class="icon danger" :disabled="writingCards" aria-label="删除当前卡片" @click="removeCardPrompt=true"><Trash2/></button>
        </nav>
        <div v-if="removeCardPrompt" role="alertdialog" class="content-card"><strong>从本次导入中移除「{{roleDraft.name}}」？</strong><button class="button" type="button" @click="removeCardPrompt=false">保留</button><button type="button" class="danger" @click="removeCardPage">确认移除</button></div>
        <p v-if="cardProgress" role="status">{{cardProgress}}</p>
        <details v-if="cardIssues.length"><summary>已跳过 {{cardIssues.length}} 个文件</summary><div v-for="(issue,i) in cardIssues" :key="i">{{issue}}</div></details>
        <fieldset class="batch-fields" :disabled="writingCards||!!cardProgress||removeCardPrompt">
        <div class="form-row image-row"><Avatar :name="roleDraft.name || '角'" :src="roleDraft.avatar" size="large" />
          <label class="button file-label">选择头像<input type="file" accept="image/png,image/jpeg,image/webp" @change="choosePicture($event, 'role')" /></label>
          <label class="button file-label">选择封面<input type="file" accept="image/png,image/jpeg,image/webp" @change="chooseCover" /></label>
          <template v-if="roleDraft.coverKey"><ChatPhoto :id="roleDraft.coverKey" small/><button type="button" class="quiet" @click="delete roleDraft.coverKey">移除封面</button></template>
          <label v-if="!cardPages.length && roleDraft.kind === 'role' && roles.some(r=>r.id===roleDraft.id)" class="button file-label">导入角色卡<input type="file" accept=".json,.png,application/json,image/png" @change="chooseCard" /></label>
          <label v-if="!cardPages.length && roleDraft.kind==='role' && !roles.some(r=>r.id===roleDraft.id)" class="button file-label">从角色卡批量创建<input type="file" multiple accept=".json,.png,.zip,application/json,image/png,application/zip,application/x-zip-compressed" @change="pickCardBatch"/></label>
          <button v-if="roleDraft.avatar" class="quiet" type="button" @click="roleDraft.avatar = ''">清除</button></div>
        <button v-if="roles.some(r=>r.id===roleDraft.id && r.kind==='role')" class="button" type="button" @click="openTemporary(roleDraft.id)"><GitBranch :size="16"/>从当前模式创建临时对话</button>
        <label>会话类型<select :disabled="roleDraft.temporary||!!cardPages.length" :value="roleDraft.freeWorld?'world':roleDraft.kind" @change="roleDraft.freeWorld=($event.target as HTMLSelectElement).value==='world';roleDraft.kind=($event.target as HTMLSelectElement).value==='role'?'role':'group'"><option value="role">单人角色</option><option value="group">群聊</option><option value="world">自由世界</option></select></label>
        <label>名称<input v-model="roleDraft.name" maxlength="80" required placeholder="输入角色或群聊名称" /></label>
        <div v-if="roleDraft.kind === 'group'" class="groups"><span>选择成员 · 已选 {{roleDraft.members.length}}</span>
          <input type="search" aria-label="搜索全部成员" placeholder="搜索全部成员" v-model="memberSearch"/>
          <label v-for="person in visibleMembers.items" :key="person.id" class="toggle-line"><input v-model="roleDraft.members" type="checkbox" :value="person.id" :disabled="!roleDraft.members.includes(person.id) && roleDraft.members.length>=(roleDraft.freeWorld?12:50)" /><Avatar :src="person.avatar" :name="person.name" :tone="person.tone" size="small"/>{{ person.name }}</label>
          <small v-if="!visibleMembers.total">没有匹配的成员</small>
          <div v-if="visibleMembers.pages>1" class="member-pages"><button type="button" class="quiet" :disabled="!visibleMembers.index" @click="memberPageIndex=visibleMembers.index-1">上一页</button><span>{{visibleMembers.index+1}} / {{visibleMembers.pages}}</span><button type="button" class="quiet" :disabled="visibleMembers.index+1>=visibleMembers.pages" @click="memberPageIndex=visibleMembers.index+1">下一页</button></div>
          <small v-if="roles.filter(item => item.kind === 'role' && item.id !== roleDraft.id).length < (roleDraft.freeWorld?1:2)" class="hint">{{roleDraft.freeWorld?'请先创建一位角色。':'请先创建至少两位角色。'}}</small></div>
        <label>个性签名<input v-model="roleDraft.signature" maxlength="100" /></label>
        <label>资料配色<select :value="roleDraft.palette || 'blue'" @change="roleDraft.palette = ($event.target as HTMLSelectElement).value as Role['palette']"><option value="blue">蓝色</option><option value="violet">紫色</option><option value="green">绿色</option></select></label>
        <label>简介<textarea v-model="roleDraft.bio" maxlength="1200" rows="2" placeholder="个人签名，可留空" /></label>
        <label v-if="roleDraft.freeWorld">目前在场<select multiple :value="roleDraft.presentActors??roleDraft.members" @change="roleDraft.presentActors=Array.from(($event.target as HTMLSelectElement).selectedOptions,o=>o.value)"><option v-for="r in roles.filter(r=>roleDraft.members.includes(r.id))" :value="r.id">{{r.name}}</option></select></label>
        <label>{{roleDraft.freeWorld?'世界背景与开场情境':'角色设定'}}<textarea v-model="roleDraft.persona" maxlength="16000" rows="4" placeholder="性格、说话风格、背景" /></label>
        <label>开场白<input v-model="roleDraft.greeting" maxlength="1000" placeholder="新建角色时放进手机对话" /></label>
        <label v-if="!roleDraft.syncMemories?.length">角色记忆<textarea v-model="roleDraft.notes" maxlength="10000" rows="3" placeholder="当前世界线中可以让角色记住的事" /></label>
        <p v-if="cardPages.length" class="hint">导入到「{{ world.name }}」<span v-if="roleDraft.lore?.length"> · 世界书 {{roleDraft.lore.length}} 条</span></p>
        <RemoteBackendControls :role="roleDraft" :workspace="data" :save="()=>undefined"/>
        <label>聊天模型<select v-model="roleDraft.provider" @change="delete roleDraft.remoteBackend"><option value="">使用默认模型</option><option v-for="row in data.providers" :key="row.id" :value="row.id">{{ row.name }} · {{ row.model }}</option></select></label>
        </fieldset><footer :class="{'batch-footer':cardPages.length}"><button class="button" type="button" :disabled="writingCards" @click="closeDialog">取消</button><button class="button primary" :disabled="!!cardProgress||writingCards||removeCardPrompt">{{cardPages.length?'全部确定（'+cardPages.length+'）':'保存'}}</button></footer>
      </form>
      <StoryPlanEditor v-else-if="modal==='plan' && planSource" :key="planSource.room.id+planSource.message.id" :room="planSource.room" :message="planSource.message" :rooms="roles" :commit="commitPlan" @close="closeDialog"/>
      <form v-else-if="modal === 'memory'" @submit.prevent="storeMemory">
        <label>主题<input v-model="memoryForm.topic" required maxlength="100" /></label>
        <label>记忆内容<textarea v-model="memoryForm.text" required maxlength="500" rows="4" /></label>
        <footer><button class="button" type="button" @click="closeDialog">取消</button><button class="button primary">保存</button></footer>
      </form>
      <form v-else-if="modal === 'affinity'" @submit.prevent="storeScore">
        <label>好感分<input v-model="scoreInput" type="number" min="1" max="100" step="1" placeholder="1–100，留空清除评分" /></label>
        <footer><button class="button" type="button" @click="closeDialog">取消</button><button class="button primary">保存</button></footer>
      </form>
      <section v-else-if="modal==='groupPrivate' && selected?.kind==='group'">
        <button v-for="person in roles.filter(r=>selected!.members.includes(r.id)&&r.kind==='role')" :key="person.id" class="detail-row" :aria-label="'和'+person.name+'私聊'" @click="continuePrivately(person)">
          <Avatar :name="person.name" :src="person.avatar" size="small"/> {{person.name}} <ChevronRight :size="16"/>
        </button>
      </section>
      <section v-else-if="modal==='reviews' && selected">
        <p v-if="!pendingReviews.length" class="hint">暂无待确认变化。</p>
        <article v-for="item in pendingReviews" :key="item.id" class="content-card">
          <h3>{{ reviewLabels[item.kind] }} · {{roleName(item.subject)}}<template v-if="item.kind==='relationship'"> ↔ {{roleName(item.target)}}</template></h3>
          <p>{{ item.kind==='mode'?modeLabel[item.value as Mode]:item.value }}</p>
          <p v-if="item.baseline && item.kind!=='scene'" class="hint">当前 · {{item.baseline}}</p>
          <button class="quiet" @click="closeDialog();searchMessages='';favoriteOnly=false;void nextTick(()=>revealMessage(item.source))">「{{ item.quote }}」 · 原消息</button>
          <div class="history-filters"><button class="quiet" @click="dismissReview(selected,item)">忽略</button>
            <button class="button primary" @click="acceptReview(selected,item)">{{item.kind==='mode'?'前往'+modeLabel[item.value as Mode]:item.kind==='scene'?'编辑场景':'确认更新'}}</button></div>
        </article>
      </section>
      <form v-else-if="modal === 'world'" @submit.prevent="storeWorld">
        <p class="hint">从「{{ world.name }}」建立独立分支。</p>
        <label>世界线名称<input v-model="worldDraft.name" maxlength="40" required placeholder="为这个分支命名" /></label>
        <p v-if="forkAnchor||forkEvent" class="hint">带入该{{forkEvent?'事件':'消息'}}为止的聊天和已确认场景。新分支的关系、好感和记忆可单独设定。</p>
        <template v-else><label class="toggle-line"><input v-model="worldDraft.copyRoles" type="checkbox" />继承当前世界线的角色与群聊</label>
        <label class="toggle-line"><input v-model="worldDraft.copyMessages" type="checkbox" :disabled="!worldDraft.copyRoles" />带上对话、剧情和动态</label>
        <label class="toggle-line"><input v-model="worldDraft.copyKnowledge" type="checkbox" :disabled="!worldDraft.copyRoles" />复制关系、世界书和角色记忆</label></template>
        <p v-if="addons.extension">插件变量与候选回复保留在原世界线。</p><footer><button class="button" type="button" @click="closeDialog">取消</button><button class="button primary">创建分支</button></footer>
      </form>
      <form v-else-if="modal === 'scene'" @submit.prevent="confirmScene">
        <p v-if="sceneReason" class="inline-error" role="status"><CircleAlert :size="17" />{{ sceneReason }}</p>
        <label>当前地点<input v-model="sceneDraft.place" maxlength="100" required placeholder="例如 图书馆入口" /></label>
        <label>剧情时间<input v-model="sceneDraft.time" maxlength="100" placeholder="例如 2027-03-12 14:30" /></label>
        <fieldset class="groups"><legend>在场角色</legend>
          <label v-for="person in roles.filter(item => !item.temporary && item.kind === 'role')" :key="person.id" class="toggle-line">
            <input v-model="sceneDraft.cast" type="checkbox" :value="person.id" />{{ person.name }}
          </label><p v-if="!roles.some(item => !item.temporary && item.kind === 'role')" class="hint">先在当前世界线创建单人角色。</p>
        </fieldset>
        <label>已发生的事<textarea v-model="sceneDraft.facts" maxlength="3000" rows="3" placeholder="在场角色可以引用的已确认事实" /></label>
        <label>过渡文案<textarea v-model="sceneDraft.transition" maxlength="1600" rows="4" placeholder="交代离开、到达、经过的时间和谁仍在场" /></label>
        <button v-if="provider" class="quiet" type="button" :disabled="draftingScene || !sceneDraft.place.trim()" @click="draftTransition"><Sparkles :size="16" />生成过渡草稿</button>
        <footer><button class="button" type="button" :disabled="busy" @click="closeDialog">取消</button>
          <button class="button primary" :disabled="busy">{{ scenePending ? '确认并继续' : '确认场景' }}</button></footer>
      </form>
      <form v-else-if="modal === 'profile'" @submit.prevent="storeProfile">
        <div class="form-row image-row"><Avatar :name="profile.name || '我'" :src="profile.avatar" size="large" />
          <label class="button file-label">选择头像<input type="file" accept="image/png,image/jpeg,image/webp" @change="choosePicture($event, 'profile')" /></label>
          <button v-if="profile.avatar" type="button" class="quiet" @click="profile.avatar = ''">恢复默认头像</button></div>
        <label>显示名称<input v-model="profile.name" maxlength="32" placeholder="我" /></label>
        <footer><button class="button" type="button" @click="closeDialog">取消</button><button class="button primary">保存</button></footer>
      </form>
      <form v-else-if="modal === 'provider'" @submit.prevent="storeProvider">
        <div v-if="!providerDraft.hasKey" class="preset-row"><button type="button" class="quiet" @click="preset('https://api.openai.com/v1','OpenAI','')">OpenAI</button>
          <button type="button" class="quiet" @click="preset('https://api.deepseek.com/v1','DeepSeek','')">DeepSeek</button>
          <button type="button" class="quiet" @click="preset('http://localhost:11434/v1','Ollama','')">Ollama</button></div>
        <label>配置名称<input v-model="providerDraft.name" maxlength="80" required placeholder="例如常用模型" /></label>
        <p class="hint">支持兼容 Chat Completions 的供应商。模型连接跟随系统网络、VPN 和系统 HTTP 代理。</p>
        <label>接口地址<input v-model="providerDraft.base" maxlength="500" required placeholder="https://api.example.com/v1" /></label>
        <label>API 密钥<input v-model="providerDraft.key" type="password" :placeholder="providerDraft.hasKey ? '已保存，留空继续使用' : '本机模型可留空'" maxlength="4096" autocomplete="off" /></label>
        <label v-if="providerDraft.hasKey" class="toggle-line"><input v-model="providerDraft.clearKey" type="checkbox" />移除已保存密钥</label>
        <label>快速任务识别模型（可选）<input v-model="providerDraft.intentModel" list="provider-models" maxlength="200" placeholder="填写后，手机对话会先判断是否交给文件助手"/></label>
        <button type="button" class="quiet" :disabled="loadingModels || !providerDraft.intentModel" @click="testRecognition">测试已保存的识别模型</button><small role="status">{{recognitionTest}}</small>
        <label>模型<input v-model="providerDraft.model" list="provider-models" maxlength="200" required placeholder="模型名称或 ID" /></label>
        <datalist id="provider-models"><option v-for="name in models" :key="name" :value="name" /></datalist>
        <button type="button" class="quiet" :disabled="loadingModels" @click="listModels">{{ loadingModels ? '正在读取…' : '读取模型列表' }}</button>
        <p v-if="models.length" class="hint">已读取 {{ models.length }} 个模型，点开模型输入框选择。</p>
        <footer><button class="button" type="button" :disabled="busy" @click="closeDialog">取消</button><button class="button primary" :disabled="busy">保存配置</button></footer>
      </form>
      <form v-else-if="modal === 'relation'" @submit.prevent="storeRelation">
        <label>关系对象<select v-model="relationDraft.to"><option value="local-user">{{ data.profile.name }}</option>
          <option v-for="person in roles.filter(role => role.kind === 'role' && role.id !== contact?.id)" :key="person.id" :value="person.id">{{ person.name }}</option></select></label>
        <label>关系名称<input v-model="relationDraft.label" maxlength="70" placeholder="留空可删除关系" /></label>
        <label>当前角色的看法<textarea v-model="relationDraft.detail" maxlength="1000" rows="3" /></label>
        <label>对方的看法<textarea v-model="relationDraft.otherDetail" maxlength="1000" rows="3" /></label>
        <label class="toggle-line"><input v-model="relationDraft.use" type="checkbox" />允许在当前世界线回复时引用</label>
        <label class="toggle-line"><input v-model="relationDraft.group" type="checkbox" />双方在场时允许群聊引用关系名称</label>
        <footer><button class="button" type="button" @click="closeDialog">取消</button><button class="button primary">保存</button></footer>
      </form>
      <form v-else-if="modal === 'post'" @submit.prevent="publishPost">
        <label>发布者<select v-model="postDraft.author" :disabled="!!editingPost||draftingPost"><option value="local-user">{{ data.profile.name }}</option>
          <option v-for="role in roles.filter(item => item.kind === 'role')" :key="role.id" :value="role.id">{{ role.name }}</option></select></label>
        <label>内容<textarea v-model="postDraft.text" maxlength="4000" rows="6" placeholder="分享一件近况…" /></label>
        <label class="file-label button">选择配图<input type="file" accept="image/png,image/jpeg,image/gif,image/webp" :disabled="processingPostImage" @change="choosePostImage"/></label>
        <div v-if="postDraft.photoKey"><ChatPhoto :id="postDraft.photoKey" small/><button type="button" class="quiet" @click="postDraft.photoKey=''">移除配图</button></div>
        <button v-if="postDraft.author !== 'local-user'" type="button" class="quiet" :disabled="draftingPost" @click="writePostDraft"><Sparkles :size="17" />{{ draftingPost ? '生成中…' : '让角色写草稿' }}</button>
        <footer><button class="button" type="button" :disabled="busy" @click="closeDialog">取消</button><button class="button primary" :disabled="busy || draftingPost || processingPostImage || (!postDraft.text.trim()&&!postDraft.photoKey)">{{editingPost?'保存修改':'发布'}}</button></footer>
      </form>
      <div v-else-if="modal === 'confirm'"><p class="multiline">{{ confirmText }}</p>
        <footer><button class="button" @click="closeDialog">取消</button><button class="button primary" @click="closeDialog(); void confirmed?.()">确认</button></footer></div>
    </div>
  </dialog>
  <OfficeExportDialog :provider="provider" :content="officeExport" @close="officeExport=undefined" />
</template>

<style scoped>
.memory-entry-points{padding:4px 16px;margin:12px 0}.memory-entry-points span{display:grid;text-align:left;gap:3px}.memory-entry-points small{font-weight:400;color:var(--muted)}
</style>

<style scoped>
.draft-writing{display:flex;align-items:flex-start;gap:8px}.draft-writing textarea{flex:1;min-width:0}.sticker-message{white-space:pre-wrap;overflow-wrap:anywhere}.sticker-message :deep(img){vertical-align:middle;margin-inline:3px}
.bubble-controls,.script-bubble-actions{display:flex;flex-wrap:wrap;gap:6px}.bubble-controls:empty{display:none}.composer-media{display:flex;align-items:center;flex-wrap:wrap;gap:3px}.composer-media :deep(.file-tool){padding:6px;display:grid;place-items:center}</style>

<style scoped>
.member-pages,.mention-list button{display:flex;align-items:center;gap:10px}.member-pages{justify-content:space-between}.draft-writing{position:relative}.mention-list{position:absolute;z-index:40;bottom:100%;left:0;background:var(--surface,#fff);padding:5px;min-width:190px;max-height:220px;overflow:auto;border:1px solid var(--line);border-radius:12px;box-shadow:0 5px 18px #293a531c}.mention-list button{background:transparent;border:0;color:inherit;padding:6px 10px;width:100%;border-radius:8px;font:inherit;text-align:left;cursor:pointer}.mention-list button:hover,.mention-list button[aria-selected=true]{background:var(--blue-soft,#e9effa)}
</style>

<style scoped>.contact-imports{padding:7px 0;color:var(--ink)}.contact-imports summary{cursor:pointer;font-weight:600}.contact-imports[open]>div{margin-top:9px}</style>

<style scoped>
.stage-launch{position:relative}.stage-cast{position:absolute;z-index:30;right:0;top:100%;min-width:185px;max-height:55vh;overflow:auto;padding:12px;background:var(--surface,#fff);border:1px solid var(--line);border-radius:12px;box-shadow:0 8px 24px #12213b22}.stage-cast b,.stage-cast small{display:block;padding:4px 6px}
</style>

<style scoped>.batch-fields{display:contents}.batch-nav,.batch-footer{display:flex;align-items:center;gap:.6rem;position:sticky;background:var(--surface,#fff);padding:.6rem;z-index:1}.batch-nav{top:0}.batch-nav span{flex:1;overflow-wrap:anywhere}.batch-footer{bottom:0}</style>

<style scoped>
.transfer-avatar{display:grid;place-items:center;flex:none;width:42px;height:42px;border-radius:13px;color:var(--blue);background:var(--blue-soft)}
.transfer-contact{border-radius:12px}.transfer-contact[aria-current="page"]{background:var(--blue-soft)}
.transfer-feed{flex:1;min-height:0;overflow:auto;padding:20px clamp(16px,4vw,54px);user-select:text}
.transfer-feed>.hint{text-align:center}.transfer-line{display:flex;align-items:flex-start;justify-content:flex-end;gap:10px;margin:16px 0}.transfer-line>div:first-child{max-width:78%;min-width:0}
.transfer-line small{display:block;text-align:right;color:var(--muted);margin-bottom:5px}
.transfer-bubble{margin:0;padding:12px 18px;border-radius:16px 4px 16px 16px;background:var(--bubble-mine);color:white;white-space:pre-wrap;overflow-wrap:anywhere;text-align:left}
.transfer-bubble.file{display:grid;gap:8px;background:var(--surface);color:var(--ink);border:1px solid var(--line)}
.transfer-bubble.file button{justify-self:start;color:var(--blue)}
.transfer-compose{display:flex;align-items:center;gap:12px}.transfer-compose textarea{flex:1;min-width:0;resize:none}
.transfer-compose button[type=submit]:enabled{background:var(--blue-strong);color:white}
</style>
