import {isObject,roleMemories,type Message,type Role,type RoleMemory} from './model.ts';
import {stageQuotePrefix} from './stageArchive.ts';

export type RecallRow={memory:RoleMemory;rank:number;reason:string;promptText?:string;selected:boolean};
export function memorySourceVersion(text:string){
  let hash=0;
  for(let i=0;i<text.length;i++)hash=(Math.imul(hash,31)+text.charCodeAt(i))|0;
  return text.length.toString(36)+'-'+(hash>>>0).toString(16);
}

export function usableMemorySource(m:Message){
  return !m.revoked && !m.failed && !m.syncDetails?.taskPending && !m.syncDetails?.stickerId &&
    (!m.syncDetails?.status || ['complete','proactive','scene-phone'].includes(String(m.syncDetails.status))) &&
    !m.text.startsWith('【任务回执 · ') && !/^(?:assistant-operation|dependent-workflow:|computer-workflow:|mobile-tool:|research-chat:|mobile-discovery:|assistant-task:|file-result:)/.test(String(m.syncDetails?.detail??''));
}
export function historySpeakerMatches(room:Role,m:Message){
  if(m.mine)return true;
  if(m.syncDetails?.speakerId)return m.syncDetails.speakerId===room.id;
  return (!m.stage || m.stage.speaker===room.name) && (!m.speaker || m.speaker===room.name);
}
export function memorySourceRoom(role:Role,m:RoleMemory,rooms:readonly Role[]){
  return !m.sourceRoom || m.sourceRoom===role.id?role:rooms.find(r=>r.world===role.world && r.id===m.sourceRoom);
}
export function memoryEvidenceCurrent(role:Role,m:RoleMemory,sources?:Map<string,Message>,rooms:readonly Role[]=[]){
  if(!m.autoKind && !(Array.isArray(m.autoEvidence)&&m.autoEvidence.length))return true;
  const room=memorySourceRoom(role,m,rooms);
  if(!room)return false;
  const index=sources??new Map(room.messages.map(msg=>[msg.id,msg]));
  const proof=m.autoEvidence;
  if(!Array.isArray(proof) || proof.length<1 || proof.length>4 || !Array.isArray(m.sourceIds))return false;
  const ids=[...new Set(proof.map(e=>e?.messageId))];
  if(ids.length!==m.sourceIds.length || !m.sourceIds.every((id,i)=>id===ids[i]))return false;
  const versions=m.sourceVersions;
  if(Array.isArray(versions) && versions.length && (versions.length!==ids.length ||
      !ids.every((id,i)=>{const msg=index.get(id);return msg && memorySourceVersion(msg.text)===versions[i];})))return false;
  if(!proof.every(e=>{
    const msg=isObject(e)&&typeof e.messageId==='string'?index.get(e.messageId):undefined;
    return msg && usableMemorySource(msg) && typeof e.quote==='string' && e.quote.length>=2 && msg.text.includes(e.quote);
  }))return false;
  const spoken=proof[proof.length-1],msg=index.get(spoken.messageId)!;
  if(m.autoKind==='explicit')return proof.every(e=>index.get(e.messageId)!.mine);
  if(m.autoKind==='history-quote')return proof.length===1 && msg.mode===m.origin && historySpeakerMatches(role,msg) &&
    m.text===(msg.mode==='story'?'剧情中':'手机对话中')+(msg.mine?'用户说过：':'角色说过：')+spoken.quote;
  if(m.autoKind!=='stage-scene')return true;
  const frame=msg.stage;
  if(!frame || proof.length>2 || msg.mine || msg.mode!=='story' || msg.syncDetails?.speakerId!==role.id)return false;
  if(spoken.quote!==frame.line && !(frame.event?.quote===spoken.quote &&
      (frame.narration.includes(spoken.quote)||frame.line.includes(spoken.quote))))return false;
  if(proof.length===1)return true;
  const answer=index.get(proof[0].messageId)!;
  return answer.mine && answer.mode==='story' && stageQuotePrefix(answer.text,150)===proof[0].quote && msg.replyTo===answer.id;
}
const noise=new Set(['老师','用户','我们','你们','这个','那个','什么','一下','原话','喜欢']);
const domains=[
  ['早餐','午餐','晚餐','晚饭','吃什么','菜谱','饮食','口味','肥肉','瘦肉','香菜','辣','海鲜','素食'],
  ['饮料','饮品','喝什么','咖啡','奶茶','茶','无糖','牛奶'],['游戏','手游','主机','攻略','碧蓝档案','蔚蓝档案','原神','星穹铁道'],
  ['音乐','听歌','歌曲','歌单','演唱会'],['绘画','画画','插画','画图','绘图'],['读书','书籍','小说','阅读'],
  ['宠物','猫咪','小猫','狗狗','小狗'],['旅行','旅游','出游','景点','行程']
];
function terms(text:string){
  const tokens=new Set(text.toLowerCase().match(/[a-z0-9_]{2,}/g)??[]);
  for(const [word] of text.matchAll(/[\p{Script=Han}]+/gu)){
    const chars=Array.from(word);
    if(chars.length===1)tokens.add(word);
    for(let i=1;i<chars.length;i++)tokens.add(chars[i-1]!+chars[i]!);
  }
  for(const term of noise)tokens.delete(term);
  return tokens;
}
const topicKey=(v:unknown)=>String(v??'').trim().toLowerCase().replace(/[^\p{L}\p{N}]/gu,'');

export function compactRecallText(text:string,query:string){
  if(text.length<=300)return text;
  const parts=(text.match(/[^。！？.!?\n]+[。！？.!?]*|[。！？.!?]+/gu)??[]).map(s=>s.trim()).filter(Boolean);
  if(parts.length<4)return text;
  const words=terms(query);
  const scores=parts.map((s,i)=>i===0||i===parts.length-1?0:[...terms(s)].filter(t=>words.has(t)).length);
  const best=Math.max(...scores);
  if(!best)return text;
  const keep=parts.map((_,i)=>i===0||i===parts.length-1||scores[i]===best);
  const excerpt=parts.map((s,i)=>keep[i]?((i && !keep[i-1]?' … ':'')+s):'').join('');
  return excerpt.length<text.length?excerpt:text;
}
export function memoryRecallPlan(role:Role,query:string,rooms:readonly Role[]=[],compact=true):RecallRow[]{
  const stored=roleMemories(role);
  if(!stored.length)return [];
  const indices=new Map<string,Map<string,Message>>();
  function index(room:Role){
    let value=indices.get(room.id);
    if(!value){value=new Map(room.messages.map(msg=>[msg.id,msg]));indices.set(room.id,value);}
    return value;
  }
  const pending=new Set<string>();
  for(const owner of [role,...rooms.filter(r=>r.world===role.world && r.id!==role.id && r.reviews?.length)]){
    for(const review of owner.reviews??[]){
      if(review.kind!=='memory' || review.subject!==role.id || !review.baseline || review.baseline===review.value)continue;
      const sources=index(owner), msg=sources.get(review.source);
      if(msg && usableMemorySource(msg) && msg.text.includes(review.quote) &&
         (review.sourceVersion===undefined || review.sourceVersion===memorySourceVersion(msg.text)) &&
         (!review.proof || review.proof.every(p=>{const m=sources.get(p.source);return m && usableMemorySource(m) && m.text.includes(p.quote);})))
        pending.add(JSON.stringify([topicKey(review.topic),review.baseline]));
    }
  }
  const skipped:RecallRow[]=[];
  const candidates=stored.filter(m=>{
    const owner=memorySourceRoom(role,m,rooms);
    const reason=m.enabled===false?'已关闭':pending.has(JSON.stringify([topicKey(m.topic),m.text]))?'有待审核的新说法，暂不引用旧内容':
      !memoryEvidenceCurrent(role,m,owner?index(owner):undefined,rooms)?'原文依据已变化':'';
    if(reason)skipped.push({memory:m,rank:0,reason,selected:false});
    return !reason;
  });
  const q=query.toLowerCase(), focus=q.trim().split('\n').pop()??'', needles=terms(q), primary=terms(focus);
  const freq=new Map<string,number>();
  const docs=candidates.map(m=>{
    const tags=Array.isArray(m.keywords)?m.keywords.filter((s):s is string=>typeof s==='string'&&!!s.trim()).map(s=>s.toLowerCase()):[];
    const text=String(m.text??'').toLowerCase(), words=terms([m.topic,text,...tags].join(' '));
    const hits=[...words].filter(w=>needles.has(w));
    hits.forEach(w=>freq.set(w,(freq.get(w)??0)+1));
    return {m,text,tags,hits};
  });
  const ranked=docs.map(({m,text,tags,hits})=>{
    const topical=hits.reduce((n,w)=>n+Math.log1p((docs.length+1)/(1+freq.get(w)!))*(primary.has(w)?3:1),0);
    const keywords=tags.filter(k=>q.includes(k)),related=domains.filter(group=>group.some(w=>q.includes(w)) && group.some(w=>text.includes(w)||tags.some(k=>k.includes(w)))).length;
    const rank=topical+5*keywords.length+8*tags.filter(k=>focus.includes(k)).length+2*related;
    const address=m.autoKind==='explicit' && m.topic==='称呼';
    const priority=m.autoKind==='role-relation'?3:address?2:m.pinned===true?1:0;
    const reason=priority===3?'角色约定':address?'稳定称呼':m.pinned===true?'置顶':keywords.length?'关键词命中':topical?'正文相关':related?'同类话题':'本轮话题未匹配';
    return {memory:m,rank,priority,reason,selected:false};
  }).sort((a,b)=>b.rank-a.rank||Number(b.memory.updatedAt??0)-Number(a.memory.updatedAt??0)||a.memory.id.localeCompare(b.memory.id));
  const priority=ranked.filter(r=>r.priority).sort((a,b)=>b.priority-a.priority);
  const recent=/记得.{0,8}(哪些|什么)|记住了.{0,6}(哪些|什么)|说过什么|回顾.{0,6}(经历|记忆)|what do you remember/i.test(focus)?
    [...ranked].sort((a,b)=>Number(b.memory.updatedAt??0)-Number(a.memory.updatedAt??0)).slice(0,3):[];
  const pool=new Set([...priority.slice(0,4),...ranked.filter(r=>r.rank>0),...priority.slice(4),...recent]);
  const chosen:RecallRow[]=[];let used=0;
  for(const row of pool){
    const original=String(row.memory.text??'');
    const promptText=compact?compactRecallText(original,query):original;
    const cost=String(row.memory.topic??'').length+promptText.length+12;
    if(chosen.length>=8 || used+cost>2400){row.reason='超过本轮条数或字符预算';continue;}
    if(!row.priority&&!row.rank)row.reason='询问过往记忆，选用近期记录';
    used+=cost;row.selected=true;chosen.push({...row,promptText});
  }
  return [...chosen,...ranked.filter(r=>!r.selected),...skipped];
}
export function recalledMemories(role:Role,query:string,rooms:readonly Role[]=[]){
  return memoryRecallPlan(role,query,rooms).filter(r=>r.selected);
}
