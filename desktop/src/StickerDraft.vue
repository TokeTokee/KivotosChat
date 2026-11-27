<script setup lang="ts">
import {onMounted,ref,watch} from 'vue';
import {photoData} from './chatImages';
const p=defineProps<{id:string;text:string;offset:number;label:string}>();
const emit=defineEmits<{edit:[text:string,offset:number];remove:[text:string,caret:number];send:[];caret:[start:number,end:number]}>();
const field=ref<HTMLElement>();
let chip:HTMLSpanElement, image:HTMLImageElement, composing=false, saved:Range|undefined;
function content(root:Node){
  let text='',offset=-1;
  function visit(node:Node){
    if(node.nodeType===Node.TEXT_NODE){text+=node.textContent??'';return;}
    if(node instanceof Element && node.hasAttribute('data-sticker')){offset=text.length;return;}
    if(node.nodeName==='BR'){text+='\n';return;}
    if((node.nodeName==='DIV'||node.nodeName==='P') && node.previousSibling)text+='\n';
    node.childNodes.forEach(visit);
  }
  root.childNodes.forEach(visit);
  return {text,offset};
}
function capture(){
  const sel=window.getSelection();
  if(sel?.rangeCount && field.value?.contains(sel.anchorNode) && field.value.contains(sel.focusNode)){
    saved=sel.getRangeAt(0).cloneRange();
    const before=saved.cloneRange();before.selectNodeContents(field.value);before.setEnd(saved.startContainer,saved.startOffset);
    const start=content(before.cloneContents()).text.length;
    emit('caret',start,start+content(saved.cloneContents()).text.length);
  }
}
function placeAfter(){
  const node=field.value;if(!node)return;
  node.focus();
  const range=document.createRange();range.setStartAfter(chip);range.collapse(true);
  const sel=window.getSelection();sel?.removeAllRanges();sel?.addRange(range);saved=range.cloneRange();
}
function draw(){
  if(!field.value||!chip||composing)return;
  const actual=content(field.value);
  const offset=Math.max(0,Math.min(p.text.length,p.offset));
  if(actual.text===p.text && actual.offset===offset && field.value.contains(chip))return;
  field.value.replaceChildren(document.createTextNode(p.text.slice(0,offset)),chip,document.createTextNode(p.text.slice(offset)));
  saved=undefined;
}
function update(){
  if(!field.value||composing)return;
  capture();const value=content(field.value);
  if(value.offset<0){
    const cursor=saved?.cloneRange();cursor?.selectNodeContents(field.value);
    if(cursor && saved)cursor.setEnd(saved.startContainer,saved.startOffset);
    emit('remove',value.text.slice(0,8000),cursor?content(cursor.cloneContents()).text.length:value.text.length);return;
  }
  const text=value.text.slice(0,8000),offset=Math.min(value.offset,text.length);emit('edit',text,offset);
  if(text!==value.text){field.value.replaceChildren(document.createTextNode(text.slice(0,offset)),chip,document.createTextNode(text.slice(offset)));placeAfter();}
}
function insertText(value:string){
  if(!field.value)return;
  field.value.focus();
  const sel=window.getSelection();
  if(saved && field.value.contains(saved.startContainer) && field.value.contains(saved.endContainer)){
    sel?.removeAllRanges();sel?.addRange(saved);
  }else placeAfter();
  document.execCommand('insertText',false,value);
}
function replaceAtCaret(start:number,end:number,value:string){
  const root=field.value;
  if(!root || !saved || !root.contains(saved.endContainer))return;
  const endRange=saved.cloneRange();
  endRange.collapse(false);
  const selection=window.getSelection();
  root.focus();selection?.removeAllRanges();selection?.addRange(endRange);
  // selection.modify works in WebView2, including tokens entered beside a sticker.
  for(let i=0;i<Array.from(p.text.slice(start,end)).length;i++)selection?.modify('extend','backward','character');
  if(!selection?.rangeCount || selection.getRangeAt(0).cloneContents().querySelector('[data-sticker]'))return;
  saved=selection.getRangeAt(0).cloneRange();insertText(value);capture();
}
function composingStarted(){composing=true;}
function composingEnded(){composing=false;update();}
function deleteSticker(direction:'backward'|'forward'){
  const root=field.value,sel=window.getSelection();
  if(!root || !sel?.rangeCount || !root.contains(sel.anchorNode) || !root.contains(sel.focusNode))return false;
  const range=sel.getRangeAt(0);
  if(!range.collapsed){
    if(!range.cloneContents().querySelector('[data-sticker]'))return false;
    range.deleteContents();update();return true;
  }
  const before=range.cloneRange();before.selectNodeContents(root);before.setEnd(range.startContainer,range.startOffset);
  const prefix=content(before.cloneContents()),all=content(root);
  if(all.offset<0 || prefix.text.length!==all.offset || (direction==='backward')!==(prefix.offset>=0))return false;
  emit('remove',all.text,all.offset);return true;
}
function beforeInput(e:InputEvent){
  if(composing||e.isComposing)return;
  if((e.inputType==='deleteContentBackward'||e.inputType==='deleteContentForward') &&
    deleteSticker(e.inputType==='deleteContentBackward'?'backward':'forward'))e.preventDefault();
}
function key(e:KeyboardEvent){
  if(e.isComposing||composing)return;
  if((e.key==='Backspace'||e.key==='Delete') && !e.altKey && !e.metaKey && !e.ctrlKey && deleteSticker(e.key==='Backspace'?'backward':'forward')){e.preventDefault();return;}
  if(e.key==='Enter'){e.preventDefault();if(e.shiftKey)insertText('\n');else emit('send');}
}
onMounted(()=>{
  chip=document.createElement('span');chip.contentEditable='false';chip.dataset.sticker='';chip.className='sticker-chip';
  image=document.createElement('img');image.alt=p.label;image.draggable=false;chip.append(image);
  draw();
  watch(()=>p.id,async (id,_old,cleanup)=>{
    let active=true;cleanup(()=>{active=false;});image.removeAttribute('src');
    const url=await photoData(id).catch(()=>'');if(active && url)image.src=url;
  },{immediate:true});
});
watch(()=>[p.text,p.offset],draw,{flush:'post'});
watch(()=>p.label,label=>{if(image)image.alt=label;});
defineExpose({replaceAtCaret,placeAfter,insertText,focus:()=>field.value?.focus()});
</script>
<template><div ref="field" class="mixed-draft" role="textbox" aria-multiline="true" aria-label="消息草稿" contenteditable="true"
  @keydown="key" @beforeinput="beforeInput" @keyup="capture" @pointerup="capture" @blur="capture" @input="update"
  @compositionstart="composingStarted" @compositionend="composingEnded"
  @paste.prevent="insertText($event.clipboardData?.getData('text/plain')??'')" @drop.prevent /></template>
<style scoped>.mixed-draft{flex:1;min-width:0;min-height:52px;max-height:170px;overflow:auto;padding:6px 4px;white-space:pre-wrap;overflow-wrap:anywhere;outline:0;line-height:1.55;cursor:text}.mixed-draft :deep(.sticker-chip){display:inline-block;vertical-align:middle;line-height:0;margin:0 3px}.mixed-draft :deep(img){width:48px;height:48px;object-fit:contain;border-radius:7px}</style>
