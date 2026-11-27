import {ref} from 'vue';
import {appendRecord,clampReviewRetries,defaultPhrases,type ReplyRecord,type ReviewConfig} from './replyReview.ts';
const configKey='chat-local-refusal-config';
const initial:ReviewConfig={enabled:true,maxRetries:1,minChars:600,phrases:[...defaultPhrases]};
function load<T>(k:string,otherwise:T):T{try{return JSON.parse(localStorage.getItem(k)??'null')??otherwise}catch{return otherwise}}
function loadConfig():ReviewConfig{
  const raw=load<Partial<ReviewConfig>>(configKey,initial);
  return {
    enabled:typeof raw.enabled==='boolean'?raw.enabled:initial.enabled,
    maxRetries:clampReviewRetries(raw.maxRetries??initial.maxRetries),
    minChars:Number.isFinite(raw.minChars)?Math.max(0,Math.min(2000,Math.floor(raw.minChars!))):initial.minChars,
    phrases:Array.isArray(raw.phrases)?raw.phrases.filter((s):s is string=>typeof s==='string'&&!!s.trim()):[...defaultPhrases],
  };
}
export const reviewConfig=ref<ReviewConfig>(loadConfig()),reviewRevision=ref(0);
export function saveReviewConfig(){
  reviewConfig.value={...reviewConfig.value,maxRetries:clampReviewRetries(reviewConfig.value.maxRetries)};
  localStorage.setItem(configKey,JSON.stringify(reviewConfig.value));
}
const key=(room:string)=>'chat-local-refusals:'+room;
export function reviewRows(room:string){void reviewRevision.value;return load<ReplyRecord[]>(key(room),[])}
export function saveReviewRows(room:string,rows:ReplyRecord[]){if(rows.length)localStorage.setItem(key(room),JSON.stringify(rows));else localStorage.removeItem(key(room));reviewRevision.value++}
export function recordRefusal(room:string,entry:ReplyRecord){saveReviewRows(room,appendRecord(reviewRows(room),entry))}
