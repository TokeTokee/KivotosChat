<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { remoteRpc } from './remoteBackend';

type Row = {id:string; revision:number; body?:string; text?:string; sender?:string; timeLabel?:string; kind?:string;
  state?:string; stateLabel?:string; label?:string; mood?:string; caption?:string; status?:string; topic?:string; category?:string;
  reply?:string; error?:string; key?:string; original?:{label?:string;caption?:string;mood?:string;enabled?:number};
  proposal?:{caption?:string;mood?:string;tags?:string[];visible_text?:string} };
type Response = {routeId?:string; revision:number; items?:Row[]; records?:Row[]; notice?:string; reminderError?:string;
  status?:{enabled?:boolean}; epoch?:number; data?:string; mime?:string; batchId?:string; pending?:number; hasMore?:boolean;
  due?:number; timeLabel?:string; text?:string; sender?:string; kind?:string; reference?:string; stickerId?:string; cancelled?:boolean};
type Section='reminder'|'sticker'|'review'|'memory'|'context'|'records';
const props=defineProps<{route:{id:string;peer:string;revision:number;allowedUsers:string[]};server:string}>();
const section=ref<Section>('reminder'), state=ref<Response>(), notice=ref(''), busy=ref(false);
const parts:[Section,string][]=[['reminder','提醒'],['sticker','表情库'],['review','表情审核'],['memory','QQ 记忆'],['context','话题'],['records','收发记录']];
const moods:Record<string,string>={smile:'微笑',happy:'开心',sad:'难过',comfort:'安慰',thanks:'感谢',cheer:'加油',confused:'疑问',surprised:'惊讶',shy:'害羞',love:'喜欢',applause:'鼓掌'};
const sender=ref(props.route.allowedUsers[0]??''), when=ref('10分钟后'), body=ref(''), kind=ref('reminder'), topic=ref(''), category=ref('note');
const label=ref(''), mood=ref('smile'), picture=ref<File>(), previewImage=ref(''), edit=ref<Row>(), offset=ref(0), enable=ref(false);
const showReviewed=ref(false), reviewId=ref('');
const reviewRows=computed(()=>state.value?.items?.filter(row=>showReviewed.value||row.state==='proposed')??[]);
const item=computed(()=>reviewRows.value.find(r=>r.id===reviewId.value)??reviewRows.value[0]);
const canStopBatch=computed(()=>!state.value?.cancelled && state.value?.items?.some(r=>['queued','processing','proposed'].includes(r.state??'')));
const states:Record<string,string>={queued:'待分析',processing:'分析中',proposed:'待审核',accepted:'已采用',rejected:'已保留原样',failed:'分析失败',stale:'已过期',cancelled:'已结束'};
const preview=ref<Response>(), requestId=ref(crypto.randomUUID()), confirmation=ref<{label:string;body:Record<string,unknown>}>();
const confirmDialog=ref<HTMLDialogElement>();
let serial=0;
function clean(){
  body.value='';topic.value='';edit.value=undefined;preview.value=undefined;previewImage.value='';confirmation.value=undefined;
  requestId.value=crypto.randomUUID();sender.value=props.route.allowedUsers[0]??'';category.value='note';kind.value='reminder';when.value='10分钟后';
}
async function run(action:string, fields:Record<string,unknown>={}, display=true){
  if(busy.value)return;
  const n=++serial, id=props.route.id;
  busy.value=true;notice.value='';
  try{
    const request=action==='records'?{action,id}:{action,routeId:id,...fields};
    const result=await remoteRpc<Response>('qq',request,props.server);
    if(n!==serial)return;
    if(result.reminderError)throw new Error(result.reminderError);
    if(action!=='records'&&result.routeId!==id)throw new Error('绑定已变化，请重新刷新。');
    if(display)state.value=result;
    notice.value=result.notice??'';
    return result;
  }catch(error){if(n===serial)notice.value=String(error);}
  finally{if(n===serial)busy.value=false;}
}
async function refresh(){
  const current=await run(section.value==='records'?'records':section.value==='review'?'sticker-review-list':section.value+'-list',section.value==='memory'?{offset:offset.value}:{});
  if(current && section.value==='reminder' && edit.value){
    const latest=current.items?.find(row=>row.id===edit.value?.id);
    if(latest?.state!=='scheduled' || latest.revision!==edit.value.revision){
      clean();notice.value='这条提醒已在服务器变化，请核对最新记录后重新编辑。';
    }
  }
}
watch([section,()=>props.server,()=>props.route.id],()=>{serial++;busy.value=false;state.value=undefined;offset.value=0;clean();void refresh();});
watch([sender,when,body,kind],()=>{preview.value=undefined;requestId.value=crypto.randomUUID();});
onMounted(refresh);
let progress:ReturnType<typeof setInterval>|undefined;
onMounted(()=>{progress=setInterval(()=>{if(section.value==='review'&&state.value?.pending&&!busy.value&&!confirmation.value)void refresh();},5000);});
onBeforeUnmount(()=>{clearInterval(progress);serial++;busy.value=true;});
watch(()=>item.value?.id,()=>{previewImage.value='';enable.value=false;});
watch(confirmation,async value=>{
  await nextTick();
  if(value&&!confirmDialog.value?.open)confirmDialog.value?.showModal();
  if(!value&&confirmDialog.value?.open)confirmDialog.value.close();
});
function ask(label:string,action:string,fields:Record<string,unknown>={}){
  confirmation.value={label,body:{action,revision:state.value?.revision??props.route.revision,...fields}};
}
async function yes(){
  const pending=confirmation.value;
  if(!pending)return;
  const {action,...fields}=pending.body;
  if(await run(String(action),fields)){clean();}
}
async function checkReminder(){preview.value=await run('reminder-preview',{sender:sender.value,when:when.value,text:body.value.trim(),kind:kind.value},false);}
async function saveReminder(){
  const p=preview.value;if(!p)return;
  if(await run('reminder-save',{revision:p.revision,requestId:requestId.value,reminderId:edit.value?.id??'',itemRevision:edit.value?.revision??0,
    sender:p.sender,kind:p.kind,text:p.text,due:p.due}))clean();
}
function editing(row:Row){
  clean();edit.value=row;body.value=row.body??row.caption??'';topic.value=row.topic??'';sender.value=row.sender??sender.value;
  if(row.kind)kind.value=row.kind;if(row.category)category.value=row.category;
  if(row.timeLabel)when.value=row.timeLabel.replace(/（北京时间）$/,'');
}
async function imagePreview(row:Row){
  previewImage.value='';
  const reply=await run('sticker-preview',{stickerId:row.id},false);
  if(reply?.stickerId===row.id && reply.data && (section.value!=='review'||item.value?.id===row.id) && ['image/jpeg','image/png','image/webp','image/gif'].includes(reply.mime??''))previewImage.value='data:'+reply.mime+';base64,'+reply.data;
}
async function upload(){
  const file=picture.value;
  if(!file||!label.value.trim())return;
  if(!file.size||file.size>140*1024){notice.value='请选择 140 KiB 以内的图片。';return;}
  const current=serial, route=props.route.id;
  try{
    const data=await new Promise<string>((resolve,reject)=>{const r=new FileReader();r.onerror=()=>reject(new Error('图片读取失败。'));r.onload=()=>resolve(String(r.result).split(',')[1]??'');r.readAsDataURL(file);});
    if(current!==serial||route!==props.route.id||section.value!=='sticker')return;
    if(await run('sticker-save',{data,mood:mood.value,label:label.value.trim(),enabled:true,revision:state.value?.revision})){picture.value=undefined;label.value='';}
  }catch(err){notice.value=String(err);}
}
async function saveMemory(){if(await run('memory-save',{revision:state.value?.revision,memoryId:edit.value?.id??'',memoryRevision:edit.value?.revision??0,
  sender:sender.value,topic:topic.value.trim(),text:body.value.trim(),category:category.value}))clean();}
async function recall(){const r=await run('memory-preview',{sender:sender.value,query:body.value.trim()},false);if(r)notice.value=r.reference||'没有匹配的记忆。';}
function batchStart(){ask('会将此绑定最多 32 张图片交给 DeepSeek 逐张付费分析，生成后可逐条审核。','sticker-review-start',{requestId:requestId.value,confirmPaid:true,revision:props.route.revision});}
</script>
<template>
<section class="qq-resources">
  <div class="section-heading"><h4>QQ {{ route.peer }}</h4><button class="quiet" @click="refresh" :disabled="busy">刷新</button></div>
  <div class="files-filters"><button v-for="[id,title] in parts" :key="id" :class="section===id?'button primary':'button'" @click="section=id">{{title}}</button></div>
  <p v-if="notice" role="status">{{notice}}</p>
  <fieldset v-if="state" :disabled="busy">
    <template v-if="section==='reminder'||section==='memory'">
      <label>所属 QQ <select v-model="sender" :disabled="!!edit"><option v-for="id in route.allowedUsers" :key="id">{{id}}</option></select></label>
      <template v-if="section==='reminder'&&state.status?.enabled">
        <input v-model="when" maxlength="100" aria-label="北京时间或延时"><select v-model="kind" aria-label="提醒类型"><option value="reminder">提醒</option><option value="followup">到时再问</option></select>
        <input v-model="body" maxlength="400" placeholder="提醒内容"><button class="button" :disabled="!body.trim()" @click="checkReminder">核对时间</button>
        <p v-if="preview">{{preview.timeLabel}} · {{preview.text}} → QQ {{route.peer}} <button class="button" @click="saveReminder">确认并安排</button></p>
      </template>
      <p v-if="section==='reminder'&&!state.status?.enabled">此绑定的提醒已关闭。</p>
      <template v-if="section==='memory'">
        <input v-model="topic" maxlength="40" placeholder="主题"><select v-model="category"><option value="note">笔记</option><option value="preference">偏好</option><option value="event">事件</option><option value="profile">资料</option></select>
        <input v-model="body" maxlength="240" placeholder="记忆内容或检索语句"><button class="button" :disabled="!body.trim()||!topic.trim()" @click="saveMemory">保存记忆</button>
        <button class="quiet" :disabled="!body.trim()" @click="recall">预览召回</button>
      </template>
      <button v-if="edit" class="quiet" @click="clean">退出编辑</button>
    </template>
    <template v-if="section==='sticker'">
      <input v-model="label" placeholder="素材名称" maxlength="60"><select v-model="mood" aria-label="情绪"><option v-for="(name,key) in moods" :value="key">{{name}}</option></select>
      <input type="file" accept="image/png,image/jpeg,image/gif,image/webp" @change="picture=($event.target as HTMLInputElement).files?.[0]">
      <button class="button" :disabled="!picture||!label.trim()" @click="upload">发布到此绑定</button>
      <img v-if="previewImage" class="qq-sticker-preview" :src="previewImage" alt="素材预览">
    </template>
    <template v-if="section==='review'">
      <button class="button" :disabled="!!canStopBatch" @click="batchStart">生成一批 AI 建议</button>
      <button v-if="canStopBatch" class="quiet" @click="ask('结束这批分析？','sticker-review-cancel',{batchId:state.batchId})">结束本批</button>
      <label><input type="checkbox" v-model="showReviewed">显示全部与失败项</label>
      <p v-if="state.pending" role="status">{{state.pending}} 张正在分析</p>
      <article v-if="item">
        <b>{{item.original?.label}} · {{states[item.state??'']||item.state}}</b>
        <button class="quiet" @click="imagePreview(item)">查看原图</button><img v-if="previewImage" class="qq-sticker-preview" :src="previewImage" alt="待审核的素材">
        <p>原用途 · {{item.original?.caption||'未填写'}} · {{moods[item.original?.mood??'']||'未分类'}}</p>
        <p v-if="item.proposal?.caption">建议 · {{moods[item.proposal.mood??'']||item.proposal.mood}} · {{item.proposal.caption}}</p>
        <p v-if="item.proposal?.tags?.length">关键词 · {{item.proposal.tags.join('、')}}</p>
        <p v-if="item.proposal?.visible_text">图中文字 · {{item.proposal.visible_text}}</p>
        <p v-if="item.error">{{item.error}}</p>
        <template v-if="item.state==='proposed'">
          <label v-if="!item.original?.enabled"><input type="checkbox" v-model="enable">同时启用这张素材</label>
          <button class="button" @click="ask('应用「'+item.original?.label+'」的新用途和情绪？','sticker-review-accept',{batchId:state.batchId,stickerId:item.id,enableForUse:enable})">应用建议</button>
          <button class="quiet" @click="ask('保留「'+item.original?.label+'」的原有用途？','sticker-review-reject',{batchId:state.batchId,stickerId:item.id})">保留原样</button>
        </template>
        <div><button class="quiet" :disabled="reviewRows.indexOf(item)===0" @click="reviewId=reviewRows[reviewRows.indexOf(item)-1]!.id">上一张</button>
          {{reviewRows.indexOf(item)+1}} / {{reviewRows.length}}
          <button class="quiet" :disabled="reviewRows.indexOf(item)+1>=reviewRows.length" @click="reviewId=reviewRows[reviewRows.indexOf(item)+1]!.id">下一张</button></div>
      </article><p v-else>暂无待审核素材。</p>
    </template>
    <article v-for="row in section==='review'?[]:state.items??state.records??[]" :key="row.id??row.key">
      <b>{{row.timeLabel||row.label||row.topic||row.original?.label||row.sender}}</b> {{row.stateLabel||row.state||row.status}}
      <p>{{row.body||row.caption||row.text||row.proposal?.caption}}</p><p v-if="row.reply">{{row.reply}}</p><p v-if="row.error">{{row.error}}</p>
      <template v-if="section==='reminder'">
        <button v-if="row.state==='draft'" class="quiet" @click="ask('按上述时间和内容安排提醒？','reminder-confirm',{reminderId:row.id,itemRevision:row.revision})">确认草稿</button>
        <button v-if="row.state==='scheduled'" class="quiet" @click="editing(row)">修改或改期</button>
        <button v-if="['scheduled','draft'].includes(row.state??'')" class="quiet" @click="ask('取消这条提醒？','reminder-cancel',{reminderId:row.id,itemRevision:row.revision})">取消提醒</button>
      </template>
      <template v-if="section==='sticker'">
        <button class="quiet" @click="imagePreview(row)">预览</button><button class="quiet" @click="editing(row)">修改用途</button>
        <button class="quiet" @click="ask('将情绪改为「'+moods[mood]+'」并启用？','sticker-tag',{stickerId:row.id,mood})">应用所选情绪</button>
        <button class="quiet" @click="ask('从这个绑定移除素材？','sticker-remove',{stickerId:row.id})">移除</button>
        <div v-if="edit?.id===row.id"><input v-model="body" maxlength="160" placeholder="图意与用途"><button class="quiet" @click="ask('保存新用途？','sticker-describe',{stickerId:row.id,caption:body})">保存用途</button></div>
      </template>
      <template v-if="section==='memory'">
        <button class="quiet" @click="editing(row)">编辑</button>
        <button v-if="row.status==='candidate'" class="quiet" @click="ask('采用这条候选记忆及其冲突替换？','memory-approve',{memoryId:row.id,memoryRevision:row.revision})">采用</button>
        <button class="quiet" @click="ask('移除这条 QQ 记忆？',row.status==='candidate'?'memory-reject':'memory-forget',{memoryId:row.id,memoryRevision:row.revision})">移除</button>
      </template>
      <button v-if="section==='context'" class="quiet" @click="ask('移除这个话题？','context-remove',{epoch:state.epoch,topicId:row.id})">移除话题</button>
    </article>
    <template v-if="section==='memory'">
      <button v-if="offset>0" class="quiet" @click="offset-=200; refresh()">上一页</button>
      <button v-if="state.hasMore" class="quiet" @click="offset+=200; refresh()">下一页</button>
    </template>
    <dialog class="dialog" ref="confirmDialog" @cancel.prevent="!busy&&(confirmation=undefined)">
      <div class="dialog-content" v-if="confirmation"><h4>QQ {{route.peer}}</h4><p>{{confirmation.label}}</p><p v-if="notice" role="status">{{notice}}</p>
        <footer><button class="button danger" @click="yes">确认</button><button class="quiet" @click="confirmation=undefined">返回</button></footer></div>
    </dialog>
  </fieldset>
</section>
</template>
<style scoped>
.qq-resources fieldset{border:0;padding:.75rem 0;min-inline-size:0}
.qq-resources fieldset>input,.qq-resources fieldset>select,.qq-resources fieldset>button{margin:.25rem}
.qq-resources article{padding:.6rem 0;border-bottom:1px solid var(--border,#d9dfe7);overflow-wrap:anywhere}
.qq-sticker-preview{display:block;max-width:14rem;max-height:14rem;object-fit:contain}
</style>
