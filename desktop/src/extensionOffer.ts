import {invoke} from '@tauri-apps/api/core';
import {shallowRef} from 'vue';
import type {Extension} from './chatExtensions';
export const offeredLayer=shallowRef<Extension|null>(null);
export async function loadLayerOffer(){offeredLayer.value=await invoke<Extension|null>('sync_read_local',{name:'sync_layer_offer'})}
export async function clearLayerOffer(){await invoke('sync_write_local',{name:'sync_layer_offer',value:null});offeredLayer.value=null}
export async function storeLayerOffer(layer:Extension){
  await invoke('sync_write_local',{name:'sync_layer_offer',value:layer});
  offeredLayer.value=layer;
}
