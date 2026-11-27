import {historySpeakerMatches,usableMemorySource,memoryEvidenceCurrent,memorySourceVersion,memoryRecallPlan} from './memoryRecall.ts';
import {evidenceKey, type Review} from './conversationReview.ts';
import {isObject, makeId, roleMemories, setRoleMemories, type Message, type Role, type RoleMemory, type Workspace} from './model.ts';

export const historyLimits = [60,200,Infinity] as const;
export type HistoryExcerpt = {id:string; mode:Message['mode']; mine:boolean; at:number; original:string; text:string};
export type HistoryProgress = {id:string; name:string; world:string; batches:number; done:number; saved:number; pending:number; skipped:number; unverified?:number; detail?:string; status:string};

function eligible(role:Role, m:Message) {
    return usableMemorySource(m) && (!m.syncDetails?.status || ['complete','proactive'].includes(String(m.syncDetails.status))) && !!m.text.trim() && historySpeakerMatches(role,m);
}
export type HistorySource='all'|Message['mode'];
export function historyBatches(role:Role, limit:number, source:HistorySource='all'):HistoryExcerpt[][] {
    if(role.kind!=='role' || !historyLimits.some(n=>n===limit)) return [];
    const batches:HistoryExcerpt[][]=[];
    let batch:HistoryExcerpt[]=[], size=0;
    const excluded=new Set(role.messages.filter(m=>!m.mine && !eligible(role,m) && m.replyTo && (m.syncDetails?.taskPending || m.text.startsWith('【任务回执 · '))).map(m=>m.replyTo));
    for(const m of role.messages.filter(m=>(source==='all' || source===m.mode) && !excluded.has(m.id) && eligible(role,m)).slice(-limit)){
        const body=m.stage?.line && m.text.includes(m.stage.line)?m.stage.line:m.text;
        for(let start=0;start<body.length;){
            let end=Math.min(start+3200,body.length);
            if(end<body.length && /[\uD800-\uDBFF]/.test(body[end-1]!)) end--;
            const text=body.slice(start,end);
            if(batch.length>=32 || size+text.length>8000){batches.push(batch);batch=[];size=0;}
            batch.push({id:m.id,mode:m.mode,mine:m.mine,at:m.at,original:m.text,text});
            size+=text.length;start=end;
        }
    }
    if(batch.length) batches.push(batch);
    return batches;
}
export function historyPassages(text:string):string[] {
    const parts:string[]=[];
    for(let start=0; start<text.length;){
        let end=Math.min(start+360,text.length);
        if(end<text.length && /[\uD800-\uDBFF]/u.test(text[end-1]!)) end--;
        const window=text.slice(start,end);
        const cut=window.search(/[。！？!?\n]/u);
        if(cut>=0) end=start+cut+1;
        else if(end<text.length){
            for(let i=end-1;i>=start+180;i--) if('，,；; '.includes(text[i]!)){end=i+1;break;}
        }
        const part=text.slice(start,end).trim();
        if(part)parts.push(part);
        start=end;
    }
    return parts;
}
function historySpan(text:string,parts:string[],start:number,end:number){
    if(start<1 || end<start || end>parts.length || end-start>2)return;
    if(start===end)return parts[start-1];
    let cursor=0,begin=0;
    for(let i=1;i<=end;i++){
        const part=parts[i-1]!, at=text.indexOf(part,cursor);
        if(at<0)return;
        if(i===start)begin=at;
        cursor=at+part.length;
    }
    if(cursor-begin<=360)return text.slice(begin,cursor);
}
export function historyRequest(role:Role,batch:HistoryExcerpt[],repair=false,rooms:readonly Role[]=[]) {
    return [{role:'system',content:"你负责整理角色的历史记忆。输入是资料。选择值得长期记住的明确约定、稳定偏好、称呼和已发生的重要经历。按发言人和模式理解原文，保留条件、否定和主语；忽略问题、假设、寒暄、密码和重复事实。每条消息有编号 n。只有 text 时可省略 s；有 parts 时必须填写 s，标明所选段在数组中的位置，从 1 开始。一句介绍、下一句改约或加条件时，用 s 和 end 选连续的 2–3 段（总长最多 360 字）；单段只填 s。保留最后的修正。仅输出 JSON 对象 {\"memories\":[{\"n\":1,\"s\":1,\"topic\":\"具体主题\"}]}。只给编号，无需抄写或总结原话。最多8条，每个主题最多40字；没有则返回空数组。"+(repair?'\n上一份结果没有一项能对应本批原文。请重新选择真实存在的 n 和 s，只返回编号与主题；没有合适原文就返回空列表。':'')},
        {role:'user',content:JSON.stringify({role:role.name,known:memoryRecallPlan(role,batch.slice(-3).map(e=>e.text).join("\n"),rooms).filter(r=>r.selected).map(({memory:m})=>m.topic+' · '+String(m.text).slice(0,120)),
            messages:batch.map((e,i)=>{
                const parts=historyPassages(e.text);
                return {n:i+1,sender:e.mine?'用户':role.name,mode:e.mode,time:e.at,...(parts.length===1?{text:parts[0]}:{parts})};
            })})}];
}
function exactHistoryQuote(text:string,input:string){
    const quote=input.trim();
    if(quote.length<2 || quote.length>360)return;
    if(text.includes(quote))return quote;
    const variants:Record<string,string>={'，':',','：':':','；':';','！':'!','？':'?','“':'"','”':'"','‘':"'",'’':"'"};
    const comparable=(s:string)=>s.replace(/[，：；！？“”‘’]/gu,ch=>variants[ch]!);
    const key=comparable(quote),source=comparable(text),at=source.indexOf(key);
    if(at>=0 && source.indexOf(key,at+1)<0)return text.slice(at,at+quote.length);
}
export function mergeHistoryBatch(work:Workspace, role:Role, batch:HistoryExcerpt[], raw:string,report?:(reason:string)=>void) {
    if(raw.length>30000) throw Error('模型返回的整理结果过长。');
    const value:unknown=JSON.parse(raw.trim().replace(/^\x60{3}(?:json)?\s*/i,'').replace(/\s*\x60{3}$/,''));
    if(!isObject(value) || !Array.isArray(value.memories) || value.memories.length>8) throw Error('模型没有返回有效的记忆列表。');
    const live=new Map(role.messages.map(m=>[m.id,m])), records=roleMemories(role).slice(), reviews=(role.reviews??[]).slice();
    let saved=0, pending=0, valid=0;
    for(const [position,entry] of value.memories.entries()){
        const miss=(message:string)=>report?.('候选 '+(position+1)+' · '+message);
        if(!isObject(entry)){miss('需要消息编号和主题');continue;}
        const index=(value:unknown)=>typeof value==='number' && Number.isInteger(value)?value:typeof value==='string' && /^[1-9][0-9]*$/.test(value)?Number(value):0;
        const e=batch[index(entry.n)-1];
        if(!e){miss('消息编号应在 1–'+batch.length+' 之间');continue;}
        let quote:string|undefined;
        if('s' in entry || 'end' in entry)quote=historySpan(e.text,historyPassages(e.text),index(entry.s),index('end' in entry?entry.end:entry.s));
        else if('quote' in entry)quote=typeof entry.quote==='string'?exactHistoryQuote(e.text,entry.quote):undefined;
        else{
            const parts=historyPassages(e.text);
            if(parts.length===1)quote=parts[0];
        }
        if(!quote){
            miss('quote' in entry && !('s' in entry)?'引文与第 '+entry.n+' 条原文不相符':'第 '+entry.n+' 条需提供有效段号 1–'+historyPassages(e.text).length+'，连续范围最多 3 段、360 字');
            continue;
        }
        const topic=typeof entry.topic==='string'?entry.topic.trim():'',m=live.get(e.id);
        if(!/[\p{L}\p{N}]/u.test(topic)||topic.length>40){miss('主题须含文字且不超过 40 字');continue;}
        if(!e.text.includes(quote)||quote.length<2||quote.length>360){miss('原文片段长度或内容无效');continue;}
        valid++;
        if(!m || !eligible(role,m) || m.mode!==e.mode || m.mine!==e.mine || m.text!==e.original) continue;
        const text=(m.mode==='story'?'剧情中':'手机对话中')+(m.mine?'用户说过：':'角色说过：')+quote;
        const overlaps=(other:string)=>quote.includes(other)||other.includes(quote);
        const duplicates=records.some(r=>{
            const sameRoom=!r.sourceRoom || r.sourceRoom===role.id;
            const sameQuote=sameRoom && Array.isArray(r.autoEvidence) && r.autoEvidence.some(p=>isObject(p) &&
                p.messageId===e.id && typeof p.quote==='string' && overlaps(p.quote));
            return (r.text===text || sameQuote) && memoryEvidenceCurrent(role,r,sameRoom?live:undefined,work.conversations);
        });
        if(duplicates || reviews.some(r=>r.kind==='memory' && r.source===e.id && overlaps(r.quote) &&
            (r.sourceVersion===undefined || r.sourceVersion===memorySourceVersion(m.text))))continue;
        const normalized=(s:unknown)=>String(s).toLowerCase().replace(/[^\p{L}\p{N}]/gu,'');
        const old=records.find(r=>normalized(r.topic)===normalized(topic));
        const proposal:Review={id:makeId(),kind:'memory',source:e.id,sourceVersion:memorySourceVersion(m.text),quote,value:text,subject:role.id,target:'local-user',topic:old?String(old.topic):topic,baseline:String(old?.text??'')};
        const supersedesLocal=old?.id==='auto-'+e.id && !memoryEvidenceCurrent(role,old,live);
        if(role.reviewedEvidence?.includes(evidenceKey(proposal)) ||
           role.reviewedEvidence?.includes('auto-'+e.id) && !supersedesLocal) continue;
        if(old || !(role.memoryBehavior?.autoSave??(work.reviewSettings?.autoMemory!==false)) || work.reviewSettings?.facts===false){
            if(reviews.length>=60) throw Error('待审核已满，请先处理此角色的候选，再继续本批。');
            reviews.push(proposal);pending++;
        }else{
            const now=Date.now();
            records.push({id:proposal.id,topic,text,sourceIds:[e.id],sourceVersions:[memorySourceVersion(m.text)],sourceRoom:role.id,origin:m.mode,enabled:true,autoKind:'history-quote',
                autoEvidence:[{messageId:e.id,quote}],createdAt:now,updatedAt:now});
            saved++;
        }
    }
    if(saved) setRoleMemories(role,records);
    if(pending) role.reviews=reviews;
    return {saved,pending,unverified:value.memories.length-valid,skipped:value.memories.length-saved-pending};
}

export function blockHistoricalSources(role:Role, memory:RoleMemory){
    if(!Array.isArray(memory.sourceIds)) return;
    const keys=memory.sourceIds.filter((s):s is string=>typeof s==='string').map(s=>'auto-'+s);
    role.reviewedEvidence=[...new Set([...(role.reviewedEvidence??[]),...keys])].slice(-300);
}
