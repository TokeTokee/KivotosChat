<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import type { Workspace } from './model';
import { configValid, defaultCompanion, onlinePolicy, nextContact, installationId, senderDevice, type CompanionConfig, type ContactPolicy } from './companion';
import { activeTier } from './remoteBackend';
import { binding, configureHosting, forgetUnconfirmedHosting, hostRevision } from './cloudCompanion';
const props = defineProps<{ work: Workspace; status: string; fork: (roleId: string, name: string) => Promise<void> }>();
const emit = defineEmits<{save:[CompanionConfig];persist:[]}>();
const draft = ref(structuredClone(defaultCompanion()));
const id = ref(''), issue = ref('');
const install = installationId();
const actors = computed(()=>props.work.conversations.filter(r=>r.world===props.work.selectedWorld && r.kind==='role'));
watch(()=>JSON.stringify(props.work.companion), value => {
  draft.value = value ? JSON.parse(value) : defaultCompanion();
  draft.value.intensity??='pro';
}, {immediate:true});
watch(()=>props.work.selectedWorld,()=>{id.value='';});
const policy = computed(()=> id.value ? draft.value.actors[id.value]?.custom : draft.value.defaults);
const owner = computed(()=>senderDevice(id.value, install,actors.value.find(r=>r.id===id.value)?.senderGrant));
const giveBack=ref(false);
function transferToPhone(){
  const r=actors.value.find(r=>r.id===id.value);if(!r||owner.value!=='desktop'||hosted.value && (!hosted.value.confirmed||hosted.value.enabled))return;
  r.senderGrant={owner:'phone',epoch:(r.senderGrant?.epoch??0)+1};giveBack.value=false;emit('persist');
}
const branchName = ref(''), showingBranch = ref(false), copying = ref(false);
const sourceName = computed(()=>props.work.worlds.find(w=>w.id===props.work.selectedWorld)?.name || '本');
const rooms = computed(()=>props.work.conversations.filter(r=>r.world===props.work.selectedWorld));
const messageCount = computed(()=>rooms.value.reduce((total,room)=>total+room.messages.length,0));
watch([id,()=>props.work.selectedWorld],()=>{showingBranch.value=false;giveBack.value=false;issue.value='';});
function prepareBranch() {
  const base = sourceName.value.slice(0,28) + ' · 此电脑';
  let name = base, index = 2;
  while (props.work.worlds.some(w=>w.name===name)) name = base + ' ' + index++;
  branchName.value=name;
  issue.value='';
  showingBranch.value=true;
}
async function copyBranch() {
  if (copying.value || !showingBranch.value) return;
  copying.value=true;
  issue.value='';
  try { await props.fork(id.value,branchName.value); showingBranch.value=false; }
  catch (err) { issue.value=String(err instanceof Error ? err.message : err); }
  finally { copying.value=false; }
}
const offline = ref(false), submitting = ref(false);
const hosted = computed(()=>{void hostRevision.value;return id.value?binding(id.value):undefined;});
const pendingIntensity=computed(()=>{
  void hostRevision.value;
  return props.work.conversations.filter(r=>{
    if(senderDevice(r.id,install,r.senderGrant)!=='desktop')return false;
    const host=binding(r.id);
    return host?.enabled && (!host.confirmed || (host.effectiveEnabled??host.enabled)!==(props.work.companion?.intensity!=='base'));
  }).length;
});
const offlinePolicy = computed(()=>id.value ? draft.value.offlineActors?.[id.value] : draft.value.offline);
function setOffline(value:boolean) {
  offline.value=value;
  if (value) draft.value.offline ??= {...draft.value.defaults};
}
function inheritOffline(value:boolean) {
  const rows = draft.value.offlineActors ??= {};
  if(value) delete rows[id.value]; else rows[id.value]={...(draft.value.offline ?? draft.value.defaults)};
}
function resetPendingHost(){
  if(id.value && window.confirm('如果旧服务器已接收请求，请先在旧服务器暂停托管，避免重复主动联系。清除这台电脑的待确认绑定？'))forgetUnconfirmedHosting(id.value);
}
async function host(enabled:boolean) {
  const role=actors.value.find(r=>r.id===id.value);
  if(!role || submitting.value)return;
  const work=props.work;
  if(!configValid(draft.value)){issue.value='请检查输入范围。';return;}
  submitting.value=true; issue.value='';
  try {
    await configureHosting(role,work,draft.value,enabled,()=>props.work===work && work.conversations.includes(role));
    emit('save',JSON.parse(JSON.stringify(draft.value)));emit('persist');
    issue.value=enabled?'服务器已确认托管。':'服务器已确认暂停，在线联系可由电脑继续。';
  } catch(e){issue.value=String(e);}
  finally{submitting.value=false;}
}
function actorSettings() { return draft.value.actors[id.value] ??= {}; }
function inherit(yes: boolean) {
  if (yes) delete actorSettings().custom;
  else actorSettings().custom = {...draft.value.defaults};
}
function save() {
  const b=(draft.value.birthday??'').trim();
  if(b){
    const m=/^(0[1-9]|1[0-2])-(0[1-9]|[12][0-9]|3[01])$/.exec(b);
    const maxDay=m?new Date(2024,Number(m[1]),0).getDate():0;
    if(!m||Number(m[2])>maxDay){issue.value='公历生日日期无效，请填写有效的 MM-DD 日期。';return;}
  }
  draft.value.birthday=b;
  const policies=[draft.value.defaults,draft.value.offline,...Object.values(draft.value.actors).map(actor=>actor.custom),...Object.values(draft.value.offlineActors??{})];
  if(policies.some(p=>p && p.start===p.end && (p.startMinute??0)===(p.endMinute??0))){issue.value='请为允许联系的时段选择不同的起止时间。';return;}
  if (!configValid(draft.value)) { issue.value='请检查时段、上限和范围。优先评论目标应在用户动态的最大评论数以内。'; return; }
  if((props.work.companion?.intensity??'pro')!==draft.value.intensity){
    const now=Date.now();
    for(const [role,clock] of Object.entries(props.work.contactRuntime??{}))clock.due=nextContact(onlinePolicy(draft.value,role),now);
  }
  issue.value=''; emit('save', JSON.parse(JSON.stringify(draft.value)));
}
const fields: [keyof Pick<ContactPolicy,'min'|'max'|'limit'|'start'|'end'>,string,number,number][]=[
  ['min','最短间隔（分）',1,1440],['max','最长间隔（分）',1,1440],['limit','每日主动联系上限',1,200],
  ['start','开始小时',0,23],['end','结束小时',0,23]
];
const socialFields: [keyof Pick<CompanionConfig,'chance'|'roleMin'|'roleMax'|'userMin'|'userMax'|'welcomeMin'|'welcomeMax'|'window'>,string][]=[
  ['chance','主动联系转为赞评的概率（%）'],['roleMin','角色动态随机评论下限'],['roleMax','角色动态随机评论上限'],
  ['userMin','用户动态随机评论下限'],['userMax','用户动态随机评论上限'],['welcomeMin','新动态优先评论目标下限'],
  ['welcomeMax','新动态优先评论目标上限'],['window','优先互动时长（分）']
];
</script>
<template>
  <form class="content-card companion-settings" @submit.prevent="save">
    <h3>主动联系与动态</h3>
    <label>使用强度<select v-model="draft.intensity"><option value="base">Base</option><option value="plus">Plus</option><option value="pro">Pro</option></select></label>
    <p class="hint">{{draft.intensity==='base'?'只回应你的消息、评论和手动操作。':draft.intensity==='plus'?'每个角色在线间隔 30～60 分钟，每日最多 8 次。离线联系按你的设置。':'在线和离线联系都按你的设置。'}}</p>
    <p v-if="pendingIntensity" class="hint">{{pendingIntensity}} 位托管角色等待服务器确认使用强度。</p>
    <label>公历生日<input placeholder="MM-DD" pattern="(0[1-9]|1[0-2])-(0[1-9]|[12][0-9]|3[01])" v-model="draft.birthday"/></label>
    <small>生日主动联系在所有强度档位自动保留</small><label><input type="checkbox" :checked="draft.festivalGreetingByIntensity?.[draft.intensity??'pro']!==false" @change="draft.festivalGreetingByIntensity={...draft.festivalGreetingByIntensity,[draft.intensity??'pro']:($event.target as HTMLInputElement).checked}"/>允许节日主动联系</label>
    <fieldset :disabled="draft.intensity==='base'" class="intensity-options"><label><input v-model="draft.enabled" type="checkbox"/>在线主动联系</label>
    <label><input v-model="draft.background" type="checkbox"/>窗口在后台时继续</label>
    <label>设置对象<select v-model="id"><option value="">默认设置</option><option v-for="a in actors" :key="a.id" :value="a.id">{{ a.name }}</option></select></label>
    <p v-if="id" class="hint">主动消息发送设备 · {{owner==='desktop'?'这台电脑':owner==='other'?'创建角色的另一台电脑':'手机或其托管服务器'}}。{{owner==='other'?'此电脑可以正常聊天。':owner==='phone'?'旧版角色沿用手机发送规则，此电脑可以正常聊天。':''}}</p>
    <p class="hint">本机发送设备编号 · <code>{{install}}</code></p>
    <template v-if="id && owner==='desktop'"><button v-if="!giveBack" type="button" class="button" @click="giveBack=true">交给手机主动发送</button>
    <div v-else><p>此电脑将立即停止这个角色的主动联系，手机收到同步记录后接手。已开启托管时请先暂停。</p><button type="button" class="button" :disabled="!!hosted&&(!hosted.confirmed||hosted.enabled)" @click="transferToPhone">确认交接</button><button type="button" class="quiet" @click="giveBack=false">取消</button></div></template>
    <template v-if="id && owner!=='desktop'">
      <button v-if="!showingBranch" type="button" class="button" @click="prepareBranch">在本机建立独立分支</button>
      <div v-else class="branch-confirm">
        <label>新世界线名称<input v-model="branchName" type="text" maxlength="40" @keydown.enter.prevent="copyBranch"/></label>
        <p>将复制「{{ sourceName }}」的 {{ actors.length }} 位角色、{{ messageCount }} 条消息，以及关系、记忆、动态和章节手记。这台电脑负责新分支的主动消息；原世界线继续由原设备负责。离线托管可在新分支单独开启。</p>
        <div><button type="button" class="button" :disabled="copying" @click="showingBranch=false">取消</button>
          <button type="button" class="button primary" :disabled="copying || !branchName.trim()" @click="copyBranch">{{ copying ? '正在创建…' : '创建并打开分支' }}</button></div>
      </div>
    </template>
    <template v-if="id && owner==='desktop'">
      <label><input type="checkbox" :checked="draft.actors[id]?.enabled !== false" @change="actorSettings().enabled=($event.target as HTMLInputElement).checked"/>允许主动联系</label>
      <label><input type="checkbox" :checked="draft.actors[id]?.posts === true" @change="actorSettings().posts=($event.target as HTMLInputElement).checked"/>允许自动发布动态</label>
      <label><input type="checkbox" :checked="!draft.actors[id]?.custom" @change="inherit(($event.target as HTMLInputElement).checked)"/>跟随默认设置</label>
    </template>
    <div v-if="policy && (!id || owner==='desktop')" class="companion-fields">
      <label v-for="[key,label,low,high] in fields.filter(([key])=>draft.intensity==='pro' || key==='start' || key==='end')" :key="key">{{label}}<input type="number" v-model.number="policy[key]" :min="low" :max="high" required/></label>
      <label>开始分钟<input type="number" min="0" max="59" :value="policy.startMinute??0" @input="policy.startMinute=Number(($event.target as HTMLInputElement).value)"/></label>
      <label>结束分钟<input type="number" min="0" max="59" :value="policy.endMinute??0" @input="policy.endMinute=Number(($event.target as HTMLInputElement).value)"/></label>
      <label>联系偏好<input maxlength="400" v-model="policy.focus"/></label>
      <label>投递模式<select v-model="policy.lane"><option value="dialogue">手机对话</option><option value="story">剧情</option><option value="follow">跟随当前</option><option value="ai">AI 判断上下文</option></select></label>
    </div>
    <details v-if="!id"><summary>动态互动设置</summary><div class="companion-fields">
      <label v-for="[key,label] in socialFields" :key="key">{{label}}<input type="number" v-model.number="draft[key]" required/></label>
    </div></details>
    <details v-if="!id"><summary>批量管理角色</summary><div v-for="a in actors.filter(r=>senderDevice(r.id,install,r.senderGrant)==='desktop')" :key="a.id" class="actor-row">
      <b>{{a.name}}</b><label><input type="checkbox" :checked="draft.actors[a.id]?.enabled!==false" @change="(draft.actors[a.id]??={}).enabled=($event.target as HTMLInputElement).checked"/>主动联系</label>
      <label><input type="checkbox" :checked="draft.actors[a.id]?.posts===true" @change="(draft.actors[a.id]??={}).posts=($event.target as HTMLInputElement).checked"/>自动动态</label>
    </div></details>
    <template v-if="draft.intensity!=='base' && (!id || owner==='desktop')">
      <label><input type="checkbox" :checked="offline" @change="setOffline(($event.target as HTMLInputElement).checked)"/>编辑离线主动联系</label>
      <template v-if="offline">
        <label v-if="id"><input type="checkbox" :checked="!draft.offlineActors?.[id]" @change="inheritOffline(($event.target as HTMLInputElement).checked)"/>跟随离线默认设置</label>
        <div v-if="offlinePolicy" class="companion-fields"><label v-for="[key,label,low,high] in fields" :key="key">{{label}}<input type="number" v-model.number="offlinePolicy[key]" :min="low" :max="key==='limit'?100:high" required/></label>
        <label>连续未回复上限<input type="number" min="1" max="10" :value="offlinePolicy.maxUnanswered??2" @input="offlinePolicy.maxUnanswered=Number(($event.target as HTMLInputElement).value)"></label>
        <label>额外消息段数<input type="number" min="0" max="4" :value="offlinePolicy.extraParts??4" @input="offlinePolicy.extraParts=Number(($event.target as HTMLInputElement).value)"></label>
        <label><input v-model="offlinePolicy.lifeEvents" type="checkbox">随机生活事件</label>
        <template v-if="offlinePolicy.lifeEvents"><label>每日事件上限<input type="number" min="1" max="30" :value="offlinePolicy.eventLimit??2" @input="offlinePolicy.eventLimit=Number(($event.target as HTMLInputElement).value)"></label>
        <label>每次机会概率（%）<input type="number" min="0" max="100" :value="offlinePolicy.eventChance??20" @input="offlinePolicy.eventChance=Number(($event.target as HTMLInputElement).value)"></label>
        <label><input v-model="offlinePolicy.lifeMedia" type="checkbox">生活媒体</label><label><input v-model="offlinePolicy.lifePython" type="checkbox">生活事件使用 Python</label></template>
      <label>开始分钟<input type="number" min="0" max="59" :value="offlinePolicy.startMinute??0" @input="offlinePolicy.startMinute=Number(($event.target as HTMLInputElement).value)"/></label>
      <label>结束分钟<input type="number" min="0" max="59" :value="offlinePolicy.endMinute??0" @input="offlinePolicy.endMinute=Number(($event.target as HTMLInputElement).value)"/></label>
      <label>联系偏好<input maxlength="400" v-model="offlinePolicy.focus"/></label>
        <label>离线投递模式<select v-model="offlinePolicy.lane"><option value="dialogue">手机对话</option><option value="story">剧情</option><option value="follow">跟随当前</option><option value="ai">AI 判断上下文</option></select></label></div>
        <template v-if="id && activeTier===3"><p class="hint">托管会把此角色的设定、记忆和最多 40 条近期消息同步到已配置的服务器，服务器调用自己的模型。电脑在线取得发送权后负责回复。</p>
          <p>托管状态 · {{ !hosted ? '未开启' : !hosted.confirmed ? '等待服务器确认' : hosted.enabled ? '已开启' : '已暂停' }}</p>
          <div><button type="button" class="button" :disabled="submitting" @click="host(true)">开启或同步托管</button>
          <button v-if="hosted" type="button" class="button" :disabled="submitting" @click="host(false)">暂停托管</button>
          <button v-if="hosted && !hosted.confirmed" type="button" class="quiet" :disabled="submitting" @click="resetPendingHost">清除待确认绑定</button></div>
        </template>
      </template>
    </template>
    </fieldset><p class="hint">{{ status || '手机创建的角色由手机或其服务器发送，桌面新角色由创建它的电脑发送。' }}</p>
    <p v-if="issue" role="alert">{{issue}}</p><button class="button primary">保存主动联系设置</button>
  </form>
</template>
<style scoped>
.intensity-options{border:0;margin:0;padding:0;min-width:0;display:grid;gap:12px}
.companion-settings{display:grid;gap:12px}.companion-fields{display:grid;gap:12px;grid-template-columns:repeat(auto-fit,minmax(160px,1fr))}
.companion-settings label{display:flex;gap:8px;align-items:center}.companion-fields label{align-items:stretch;flex-direction:column}
.companion-settings :is(select,input[type=number]){padding:8px;min-width:0;color:inherit;background:var(--surface);border:1px solid var(--border);border-radius:8px}
.companion-settings button{justify-self:start}
.actor-row{display:flex;align-items:center;flex-wrap:wrap;gap:12px;padding-block:6px}
.branch-confirm{display:grid;gap:10px;border:1px solid var(--border);border-radius:10px;padding:12px}.branch-confirm p{margin:0}.branch-confirm div{display:flex;gap:8px;flex-wrap:wrap}
</style>
