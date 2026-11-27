import {invoke} from '@tauri-apps/api/core';
import {reactive,shallowRef} from 'vue';
import {digestText} from './hermesDelivery';
import {studyRepository,type StudyHistory} from './studyHistory';
const filename=async(world:string)=>'sync_study_'+await digestText(world);
export const latestStudy=shallowRef<StudyHistory>();
export const studies=studyRepository({
  get:async world=>invoke<StudyHistory|null>('sync_read_local',{name:await filename(world)}),
  set:async history=>{await invoke('sync_write_local',{name:await filename(history.world),value:history});latestStudy.value=history;},
});
export const pendingStudyTurns=reactive(new Set<string>());
