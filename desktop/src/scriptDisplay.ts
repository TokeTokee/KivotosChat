import {shallowReactive} from 'vue';
type CardFrame={id:string;title:string;side:string;html:string};
export function shownFrames(room:string,id:string,before:string,side:string){const row=overlays.get(key(room,id));return row?.before===before?row.frames.filter(f=>f.side===side):[]}
type Overlay={owner:string;before:string;text:string;frames:CardFrame[]};
const overlays=shallowReactive(new Map<string,Overlay>());
const key=(room:string,id:string)=>JSON.stringify([room,id]);
export function shownText(room:string,id:string,before:string){const row=overlays.get(key(room,id));return row?.before===before?row.text:before}
export function setDisplayed(owner:string,room:string,id:string,before:string,value:unknown,frames:CardFrame[]=[]){
  if(!Array.isArray(frames)||frames.length>32||frames.some(f=>!f||typeof f.html!=="string"||f.html.length>40000||typeof f.id!=="string"))throw Error("状态栏资料无效");
  if(value!==null&&(typeof value!=='string'||value.length>40000))throw Error('显示正文无效');
  if(value===null)overlays.delete(key(room,id));else overlays.set(key(room,id),{owner,before,text:value,frames});
}
export function clearDisplayed(owner:string){ranges.delete(owner);releaseActions(owner);for(const [id,row] of overlays)if(row.owner===owner)overlays.delete(id)}

type ScriptAction={id:string;label:string;disabled:boolean};
type ActionGroup={owner:string;before:string;buttons:ScriptAction[];run:(id:string)=>void};
const actionRows=shallowReactive(new Map<string,ActionGroup[]>());
export function displayedActions(room:string,id:string,before:string){
  return (actionRows.get(key(room,id))??[]).filter(g=>g.before===before).flatMap(g=>g.buttons.map(b=>({...b,key:g.owner+':'+b.id,run:()=>{if(!b.disabled)g.run(b.id)}})));
}
export function setDisplayedActions(owner:string,room:string,id:string,before:string,buttons:unknown,run:(id:string)=>void){
  if(!Array.isArray(buttons)||buttons.length>32||buttons.some(b=>!b||typeof b.id!=='string'||b.id.length>40||typeof b.label!=='string'||b.label.length>120||typeof b.disabled!=='boolean'))throw Error('楼层按钮无效');
  const k=key(room,id),groups=(actionRows.get(k)??[]).filter(g=>g.owner!==owner||(!buttons.length&&g.before!==before));
  if(buttons.length)groups.push({owner,before,buttons,run});
  if(groups.length)actionRows.set(k,groups);else actionRows.delete(k);
}
function releaseActions(owner:string){
  for(const [k,groups] of actionRows){
    if(!groups.some(g=>g.owner===owner))continue;
    const kept=groups.filter(g=>g.owner!==owner);
    if(kept.length)actionRows.set(k,kept);else actionRows.delete(k);
  }
}

const ranges=shallowReactive(new Map<string,{room:string;ids:Set<string>}>());
export function setDisplayRange(owner:string,room:string,ids:string[]|null){
  if(ids===null)ranges.delete(owner);else ranges.set(owner,{room,ids:new Set(ids)});
}
export function withinDisplayRange(room:string,id:string){
  for(const range of ranges.values())if(range.room===room&&!range.ids.has(id))return false;
  return true;
}
