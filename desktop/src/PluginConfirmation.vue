<script setup lang="ts">
import {onBeforeUnmount,ref} from 'vue';
const dialog=ref<HTMLDialogElement>(),question=ref('');
let resolveAnswer:((value:boolean)=>void)|undefined;
function finish(value:boolean){resolveAnswer?.(value);resolveAnswer=undefined}
function ask(text:string){
  const el=dialog.value;
  if(!el||el.open)return Promise.resolve(false);
  question.value=text;el.returnValue='';el.showModal();
  return new Promise<boolean>(resolve=>{resolveAnswer=resolve});
}
onBeforeUnmount(()=>finish(false));
defineExpose({ask});
</script>
<template><dialog ref="dialog" class="dialog" aria-label="确认插件操作" @close="finish(dialog?.returnValue==='yes')"><form method="dialog" class="dialog-content">
<h3>{{question}}</h3><footer><button class="button" value="no" autofocus>取消</button><button class="button danger" value="yes">确认</button></footer>
</form></dialog></template>
