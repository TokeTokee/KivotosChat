<script setup lang="ts">
import {computed,onBeforeUnmount,onMounted,ref,watch} from 'vue';
import StageActor from './StageActor.vue';
import {design,resolveMedia} from './stageLibrary';
import {photoData} from './chatImages';
import type {StageFrame} from './storyStage';
import type {Role} from './model';
const p=defineProps<{frame?:StageFrame;room:Role;roles:Role[];turn?:string}>();
const place=computed(()=>p.frame?.place??p.room.name);
const custom=ref(''),bgkey=computed(()=>design(p.room.id,place.value,'background'));
watch(bgkey,async(k,_,clear)=>{let active=true;clear(()=>{active=false;});custom.value='';if(k.startsWith('photo:')){const s=await photoData(k.slice(6)).catch(()=>'');if(active)custom.value=s;}},{immediate:true});
const background=computed(()=>custom.value||resolveMedia(p.room.id,place.value,'background')?.src);
const music=computed(()=>resolveMedia(p.room.id,place.value,'music')?.src),cue=computed(()=>resolveMedia(p.room.id,place.value,'sound')?.src);
const player=ref<HTMLAudioElement>(),effect=ref<HTMLAudioElement>();
function play(){if(music.value&&!document.hidden)void player.value?.play().catch(()=>{});}
function visibility(){if(document.hidden){player.value?.pause();effect.value?.pause();}else play();}
onMounted(()=>{document.addEventListener('visibilitychange',visibility);play();});
onBeforeUnmount(()=>{document.removeEventListener('visibilitychange',visibility);player.value?.pause();effect.value?.pause();});
watch(()=>p.turn,(v,old)=>{if(!v||!old||document.hidden||!cue.value||!effect.value)return;effect.value.currentTime=0;void effect.value.play().catch(()=>{});});
</script>
<template><div class="scene" :class="frame?.backdrop" @pointerdown="play">
<Transition name="back"><img v-if="background" :key="background" :src="background" class="backdrop" alt=""/></Transition>
<Transition name="cut"><i :key="frame?.transition==='fade'?turn:place" class="cut" :class="{instant:frame?.transition==='cut'}" aria-hidden="true"></i></Transition><span class="location">{{place}}</span>
<div class="cast-line"><TransitionGroup name="cast">
<StageActor v-for="name in (frame?.onStage??[frame?.speaker??room.name])" :key="name" :name="name" :turn="turn" :motion="frame?.motion" :role="roles.find(r=>r.world===room.world&&r.kind==='role'&&r.name===name)" :speaking="name===(frame?.speaker??room.name)" :mood="name===frame?.speaker?frame.mood:'calm'" :ensemble="(frame?.onStage?.length??1)>1"/>
</TransitionGroup></div><slot/><audio v-if="music" ref="player" :src="music" loop @canplay="play"/><audio v-if="cue" ref="effect" :src="cue" preload="auto"/></div></template>
<style scoped>
.scene{position:relative;isolation:isolate;height:clamp(145px,30vh,300px);overflow:hidden;background:radial-gradient(ellipse at 25% 0%,#83b4c5,transparent 60%),linear-gradient(120deg,#425875,#203f58 55%,#967c78)}
.scene.cafe{background:center/cover url('./assets/stage/cafe.jpg')}.scene.library{background:center/cover url('./assets/stage/library.jpg')}.backdrop{position:absolute;inset:0;width:100%;height:100%;object-fit:cover;z-index:-1}
.location{position:absolute;top:14px;left:18px;padding:5px 13px;border-radius:20px;background:#132d4ce6;color:white;font-size:13px;z-index:1}
.cast-line{position:relative;isolation:isolate;z-index:0;display:flex;height:100%;padding:0 3%}.cast-enter-active,.cast-leave-active,.cast-move{transition:transform .35s ease,opacity .3s ease}.cast-enter-from{opacity:0;transform:translateX(24px)}.cast-leave-to{opacity:0;transform:translateX(-22px)}.cast-leave-active{position:absolute;width:33%}.back-enter-active,.back-leave-active{transition:opacity .3s}.back-enter-from,.back-leave-to{opacity:0}@media(prefers-reduced-motion:reduce){.cast-line>*,.backdrop{transition:none!important}}
.cut{position:absolute;inset:0;z-index:1;pointer-events:none}.cut-enter-active.instant{animation:none}.cut-enter-active{animation:curtain .46s ease-out}@keyframes curtain{from{background:#071624bd}to{background:transparent}}@media(prefers-reduced-motion:reduce){.cut-enter-active{animation:none}}
</style>