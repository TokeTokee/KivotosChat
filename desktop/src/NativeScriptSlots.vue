<script setup lang="ts">
import {computed} from 'vue';
import {slotGroups} from './nativeScriptSlots';
const p=defineProps<{slotName:string;room?:string;row?:string}>();
const controls=computed(()=>Array.from(slotGroups).flatMap(([owner,g])=>
  p.room&&g.room!==p.room?[]:g.items.filter(i=>i.slot===p.slotName&&(!i.row||i.row===p.row)).map(item=>({owner,g,item}))));
</script>
<template><div v-if="controls.length" class="native-slots"><button v-for="{owner,g,item} in controls" :key="owner+item.id" class="quiet" :disabled="item.disabled" @click="g.click(item.id,row)">{{item.label}}</button></div></template>
<style scoped>.native-slots{display:flex;align-items:center;flex-wrap:wrap;gap:6px}</style>
