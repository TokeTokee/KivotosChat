<script setup lang="ts">
import { Smile, Image as ImageIcon, ScanEye, HeartPlus, X, Plus } from '@lucide/vue';
import { ref,watch,onUnmounted } from 'vue';
import { invoke } from '@tauri-apps/api/core';
import ChatPhoto from './ChatPhoto.vue';
import { photoData,storePhoto,type ChatPhoto as Photo } from './chatImages';
import type {Provider} from './model';
const props=defineProps<{draft?:Photo;stickers:string[];names?:Record<string,string>;provider?:Provider}>();
const emit=defineEmits<{attach:[value?:Photo]; stickers:[value:string[]]; caption:[text:string]; rename:[id:string,label:string];emoji:[value:string]}>();
const tray=ref(false),issue=ref(''),busy=ref(false),picker=ref<HTMLInputElement>();
const tab=ref<'emoji'|'stickers'>('emoji');
const emojiList='😀 😄 😂 🤣 🙂 😉 😊 🥰 😍 🤩 😘 😋 😎 🤔 🫡 🤭 😳 🥹 🥺 😭 😅 😮 😴 🫠 😏 😑 😬 🙄 🥳 😤 😱 😇 🤗 👍 👎 👌 ✌️ 🤝 🙏 👏 💪 🫶 👀 ❤️ 🧡 💙 💔 ✨ ⭐ 🔥 🎉 🌸 🍰 ☕ 🎮'.split(' ');
const addToLibrary=ref(false);
function openPicker(library=false){addToLibrary.value=library;picker.value?.click();}
let alive=true;onUnmounted(()=>{alive=false;});
const toolsEl=ref<HTMLElement>();
watch(tray,(open,_,cleanup)=>{
  selecting.value=false;selectedIds.value=[];
  if(!open)return;
  const outside=(e:PointerEvent)=>{if(!toolsEl.value?.contains(e.target as Node))tray.value=false;};
  const escape=(e:KeyboardEvent)=>{if(e.key==='Escape')tray.value=false;};
  document.addEventListener('pointerdown',outside);document.addEventListener('keydown',escape);
  cleanup(()=>{document.removeEventListener('pointerdown',outside);document.removeEventListener('keydown',escape);});
});
const query=ref(''),selecting=ref(false),selectedIds=ref<string[]>([]);
const filtered=()=>props.stickers.filter(id=>(props.names?.[id]??'').toLocaleLowerCase().includes(query.value.trim().toLocaleLowerCase()));
function removeSelected(){
  emit('stickers',props.stickers.filter(id=>!selectedIds.value.includes(id)));
  selectedIds.value=[];selecting.value=false;
}
async function choose(e:Event){
  const input=e.target as HTMLInputElement,file=input.files?.[0];input.value='';if(!file)return;
  busy.value=true;issue.value='';
  try{const transparent=addToLibrary.value||file.type==='image/png'||file.type==='image/webp';const id=await storePhoto(file,transparent);if(!alive)return;
    if(addToLibrary.value)emit('stickers',[...new Set([id,...props.stickers])].slice(0,100));
    else emit('attach',{id});}
  catch(e){issue.value=String(e);}finally{busy.value=false;}
}
async function describe(){
  const p=props.provider,id=props.draft?.id;if(!p||!id)return;
  busy.value=true;issue.value='';
  try{
    const image=await photoData(id);
    const text=await invoke<string>('describe_chat_photo',{id:p.id,model:p.model,base:p.base,image});
    if(alive && props.draft?.id===id)emit('caption',text);
  }catch(e){issue.value=String(e);}finally{busy.value=false;}
}
</script>
<template><div ref="toolsEl" class="media-tools">
  <button class="tool-icon" title="表情" aria-label="表情" :aria-expanded="tray" @click="tray=!tray"><Smile :size="21"/></button>
  <button class="tool-icon" title="图片" aria-label="图片" :disabled="busy" @click="openPicker()"><ImageIcon :size="21"/></button>
  <input ref="picker" hidden type="file" accept="image/png,image/jpeg,image/webp,image/gif" @change="choose"/>
  <template v-if="draft && !draft.sticker"><ChatPhoto :id="draft.id" small/><button class="tool-icon" title="用当前模型识图" aria-label="用当前模型识图" :disabled="busy||!provider" @click="describe"><ScanEye :size="20"/></button>
  <button v-if="!stickers.includes(draft.id)" class="tool-icon" title="收藏表情" aria-label="收藏表情" :disabled="stickers.length>=100" @click="emit('stickers',[draft.id,...stickers])"><HeartPlus :size="20"/></button>
  <input v-else :key="draft.id" :value="names?.[draft.id]??''" placeholder="表情含义（填后角色可用）" maxlength="60" @change="emit('rename',draft.id,($event.target as HTMLInputElement).value.trim())" />
  <button class="tool-icon" title="移除图片" aria-label="移除图片" @click="emit('attach')"><X :size="19"/></button></template>
  <div v-if="tray" class="sticker-tray" role="region" aria-label="选择表情" @keydown.esc.stop="tray=false">
  <header><button :aria-pressed="tab==='emoji'" @click="tab='emoji'">Emoji</button><button :aria-pressed="tab==='stickers'" @click="tab='stickers'">我的表情</button><button class="close-tray" title="关闭" aria-label="关闭表情面板" @click="tray=false"><X :size="16"/></button></header>
  <div v-if="tab==='emoji'" class="emoji-grid"><button v-for="e in emojiList" :key="e" :aria-label="'插入 '+e" @click="emit('emoji',e);tray=false">{{e}}</button></div>
  <div v-else class="my-stickers"><div class="sticker-actions"><button class="quiet" :disabled="busy||stickers.length>=100" @click="openPicker(true)"><Plus :size="16"/>添加表情</button><span v-if="!stickers.length" class="hint">收藏的图片会显示在这里。</span>
  <input v-if="stickers.length" type="search" aria-label="搜索表情" v-model="query" placeholder="搜索表情"/>
  <button v-if="stickers.length" class="quiet" @click="selecting=!selecting;selectedIds=[]">{{selecting?'完成':'管理'}}</button>
  <template v-if="selecting"><button class="quiet" @click="selectedIds=[...new Set([...selectedIds,...filtered()])]">选中筛选结果</button><button class="quiet" :disabled="!selectedIds.length" @click="removeSelected">移除所选（{{selectedIds.length}}）</button></template>
  </div><div class="sticker-grid"><span v-for="id in filtered()" :key="id"><label v-if="selecting"><input type="checkbox" v-model="selectedIds" :value="id"/><ChatPhoto :id="id" small/></label><input v-if="selecting" class="sticker-name" :aria-label="'表情含义 '+(names?.[id]??'')" :value="names?.[id]??''" maxlength="60" placeholder="表情含义" @change="emit('rename',id,($event.target as HTMLInputElement).value.trim())"/><button v-else class="quiet" aria-label="使用表情" @click="emit('attach',{id,sticker:true});tray=false"><ChatPhoto :id="id" small/></button>
  <button v-if="selecting" class="remove-sticker" aria-label="取消收藏表情" @click="emit('stickers',stickers.filter(s=>s!==id))">×</button></span></div></div></div>
  <span role="status" v-if="busy||issue">{{busy?'正在处理…':issue}}</span>
</div></template>
<style scoped>
.media-tools,.my-stickers,header{display:flex;align-items:center;gap:6px;flex-wrap:wrap}.media-tools{position:relative;width:fit-content;max-width:100%}
.tool-icon,.emoji-grid button,header button{border:0;background:transparent;color:inherit;border-radius:8px;cursor:pointer}
.tool-icon{display:grid;place-items:center;height:34px;width:34px}.tool-icon:hover,.emoji-grid button:hover,header button[aria-pressed=true]{background:var(--blue-soft,#edf2f8);color:var(--blue,#315b95)}
.sticker-tray{position:absolute;z-index:20;left:0;bottom:calc(100% + 5px);width:min(355px,65vw);max-height:min(330px,45vh);overflow:auto;padding:10px;border:1px solid var(--line,#ccd4dd);background:var(--surface,#fff);border-radius:12px;box-shadow:0 8px 28px #1627422a}
header{margin-bottom:8px}header button{padding:7px 10px}.close-tray{margin-left:auto}.emoji-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(34px,1fr));gap:2px}.emoji-grid button{font-size:22px;line-height:1.6}.my-stickers{gap:8px}.my-stickers input{max-width:175px}
.my-stickers{display:block}.sticker-actions{display:flex;gap:6px;align-items:center;flex-wrap:wrap}.sticker-actions input{flex:1;min-width:80px;padding:6px 8px;border:1px solid var(--line);border-radius:8px}.sticker-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(60px,1fr));gap:6px;margin-top:10px}.sticker-grid>span{position:relative;display:grid;place-items:center;min-width:0}.sticker-grid img{object-fit:contain}.remove-sticker{position:absolute;right:0;top:0;border:0;border-radius:100%;width:21px;height:21px;background:var(--blue,#345590);color:white;cursor:pointer}.sticker-grid .sticker-name{width:100%;min-width:0}.sticker-grid label{display:grid;place-items:center;overflow-wrap:anywhere;font-size:.8em}
</style>
