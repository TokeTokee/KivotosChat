<script setup lang="ts">
import {ref,watch} from 'vue';
const props=defineProps<{report:string}>();
const copyStatus=ref('');
async function copyReport(){
  try{await navigator.clipboard.writeText(props.report);copyStatus.value='已复制';}
  catch{copyStatus.value='可选中下方记录复制';}
}
watch(()=>props.report,()=>{copyStatus.value='';});
</script>
<template>
<details class="stage-report"><summary>查看备稿记录</summary><button class="button" type="button" @click="copyReport">{{copyStatus||'复制备稿记录'}}</button><pre>{{report}}</pre></details>
</template>
<style scoped>
.stage-report{width:100%;min-width:0}.stage-report summary{cursor:pointer}.stage-report pre{white-space:pre-wrap;font:inherit;line-height:1.6;max-height:18em;overflow:auto;user-select:text}
</style>
