import {FAMILY,presetText,presetNudge} from './presets.mjs';

const q=value=>JSON.stringify(value);

/**
 * beforeRequest 源码。约定：
 * - event.body.messages 已带本协议指纹时返回 null（同一轮不重复注入，多个预设也不会叠加）；
 * - 任一条消息不是 role+content 两字段时放弃本次补丁，避免破坏工具调用等结构化请求；
 * - 追加消息后仍要满足宿主上限（100 条 / 240000 字节），否则放弃；
 * - patchId 在 a/b 之间交替，下一轮据此轮换收尾措辞，减少模型对固定句式的钝化。
 */
export function beforeRequestSource(preset){
  const temp=preset.temperature??null;
  const topP=preset.topP??null;
  const nudgeA=presetNudge(preset);
  const nudgeB=FAMILY+' · '+preset.key+'】继续，接住上一句，只输出正文。';
  return String.raw`var FAMILY=${q(FAMILY)};
var TEXT=${q(presetText(preset))};
var NUDGE_A=${q(nudgeA)};
var NUDGE_B=${q(nudgeB)};
var PLACE=${q(preset.place)};
var KEY=${q(preset.key)};
var TEMP=${temp===null?'null':String(temp)};
var TOPP=${topP===null?'null':String(topP)};
function u8(s){
  var n=0,i=0,c=0;
  for(;i<s.length;i+=1){
    c=s.charCodeAt(i);
    if(c<128){n+=1}else if(c<2048){n+=2}else if(c>=55296&&c<=56319){n+=4;i+=1}else{n+=3}
  }
  return n;
}
var rows=event&&event.body&&event.body.messages;
if(!Array.isArray(rows)||rows.length<1)return null;
if(rows.length>(PLACE==='dual'?98:99))return null;
var i=0,row=null,total=0,keys=0,seen=false;
for(;i<rows.length;i+=1){
  row=rows[i];
  if(!row||typeof row.role!=='string'||typeof row.content!=='string')return null;
  if(!(row.role==='system'||row.role==='user'||row.role==='assistant'))return null;
  keys=0;
  for(var name in row){if(Object.prototype.hasOwnProperty.call(row,name))keys+=1}
  if(keys!==2)return null;
  if(row.content.indexOf(FAMILY)>=0){seen=true;break}
  total+=u8(row.content);
}
var last=String((event&&event.lastPatchId)||'');
var mark=last.slice(-1)==='a'?'b':'a';
// 本请求里已经有协议了：可能是续写分片，也可能是另一份预设先跑过。
// 只补采样参数，让分片沿用同一温度；不再动 messages。
if(seen){
  var sampling={patchId:KEY+'-'+mark};
  if(TEMP!==null)sampling.temperature=TEMP;
  if(TOPP!==null)sampling.top_p=TOPP;
  return sampling;
}
if(total+u8(TEXT)+u8(NUDGE_A)+u8(NUDGE_B)+16>240000)return null;
var next=[];
for(i=0;i<rows.length;i+=1)next.push({role:rows[i].role,content:rows[i].content});
if(PLACE!=='recency')next.unshift({role:'system',content:TEXT});
if(PLACE==='recency'||PLACE==='dual'){
  var at=next.length;
  while(at>0&&next[at-1].role==='system')at-=1;
  next.splice(at,0,{role:'system',content:PLACE==='recency'?TEXT:(mark==='a'?NUDGE_A:NUDGE_B)});
}
var patch={messages:next,patchId:KEY+'-'+mark};
if(TEMP!==null)patch.temperature=TEMP;
if(TOPP!==null)patch.top_p=TOPP;
return patch;`;
}

/**
 * afterResponse 源码。只做会改善投递、又不会改动剧情的事：
 * 去围栏、去开场客套、修 JSON（尾逗号与弯引号）、去结尾的“（注：…）”旁白。
 * 正文没变化时返回 null，宿主沿用原值。
 */
export function afterResponseSource(preset){
  const stripOutro=preset.stripOutro===true?'true':'false';
  return String.raw`var STRIP=${stripOutro};
var text=event&&typeof event.text==='string'?event.text:'';
if(!text)return null;
var next=text.replace(/^\uFEFF/,'').replace(/[\u200B-\u200D\uFEFF]/g,'');
next=next.replace(/^\s+/,'').replace(/\s+$/,'');
var fence=/^\u0060{3}[A-Za-z0-9_+-]*[ \t]*\r?\n([\s\S]*?)\r?\n?\u0060{3}$/;
var hit=fence.exec(next);
if(hit&&hit[1])next=hit[1].replace(/^\s+/,'').replace(/\s+$/,'');
var lead=/^(?:好的|当然|没问题|以下是|明白了|收到|可以|Sure|Okay|Here)[，,。:：\s]*([\[{][\s\S]*)$/;
var head=lead.exec(next);
if(head&&head[1])next=head[1];
if(next.charAt(0)==='{'||next.charAt(0)==='['){
  var repaired=next.replace(/[\u201c\u201d]/g,'"').replace(/[\u2018\u2019]/g,"'").replace(/,\s*([\]}])/g,'$1');
  if(repaired!==next){
    try{JSON.parse(repaired);next=repaired}catch(error){}
  }
}
if(STRIP&&next.indexOf('\n')>=0){
  var lines=next.split('\n'),outro=/^\s*[（(]\s*(注|说明|提示|附注|注记|Note|PS|P\.S\.)[:：]/;
  var trimmed=false;
  while(lines.length>1&&outro.test(lines[lines.length-1])){lines.pop();trimmed=true}
  if(trimmed)next=lines.join('\n').replace(/\s+$/,'');
}
if(!next||next===text)return null;
return {text:next};`;
}
