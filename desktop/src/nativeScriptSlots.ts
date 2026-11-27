import {shallowReactive} from 'vue';
type Item={id:string;slot:string;label:string;row?:string;disabled?:boolean};
type Group={room:string;items:Item[];click:(id:string,row?:string)=>void};
export const slotGroups=shallowReactive(new Map<string,Group>());
export function publishSlots(owner:string,room:string,items:Item[],click:(id:string,row?:string)=>void){
  if(!Array.isArray(items)||items.length>32||items.some(i=>!i||typeof i.id!=='string'||i.id.length>80||!['header','composer','message','settings'].includes(i.slot)||typeof i.label!=='string'||!i.label.trim()||i.label.length>80))throw Error('扩展控件无效');
  slotGroups.set(owner,{room,items,click});
}
