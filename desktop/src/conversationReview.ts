import {memoryRecallPlan,memorySourceVersion,usableMemorySource} from './memoryRecall.ts';
export {memoryEvidenceCurrent,recalledMemories} from './memoryRecall.ts';
import { stageQuotePrefix } from './stageArchive.ts';
import { isId, isObject, makeId, roleMemories, setRoleMemories, validScore, type Message, type Mode, type Role, type Workspace } from './model.ts';
export type LoreEntry = {
    id: string;
    title: string;
    keys: string;
    text: string;
    enabled: boolean;
    secondary?: string;
    selective?: boolean;
    caseSensitive?: boolean;
    priority?: number;
    scope?: Mode | 'both';
};
export type Review = {
    id: string;
    kind: 'relationship' | 'memory' | 'affinity' | 'mode' | 'scene';
    source: string;
    sourceVersion?: string;
    quote: string;
    value: string;
    subject: string;
    target: string;
    topic: string;
    baseline: string;
    witnesses?:string[];
    proof?: {source:string;quote:string}[];
};
export function matchingLore(entries: LoreEntry[] | undefined, query: string, mode?: Mode, budget = 2400) {
    const candidates = (entries ?? []).filter(row => {
        if (!row.enabled || mode && row.scope && row.scope !== 'both' && row.scope !== mode)
            return false;
        const subject = row.caseSensitive ? query : query.toLocaleLowerCase();
        const hit = (keys: string) => keys.split(/[,，、;\n]+/).some(key => {
            const needle = key.trim();
            return needle && subject.includes(row.caseSensitive ? needle : needle.toLocaleLowerCase());
        });
        return (!row.keys.trim() || hit(row.keys)) && (!row.secondary || !row.selective && row.keys.trim() || hit(row.secondary));
    }).sort((a, b) => (b.priority ?? 100) - (a.priority ?? 100));
    const seen = new Set<string>();
    let remaining = budget;
    return candidates.filter(row => {
        const cost = row.title.length + row.text.length + 4;
        if (cost > remaining || seen.has(row.text))
            return false;
        remaining -= cost;
        seen.add(row.text);
        return true;
    }).slice(0, 16);
}
export function validLore(row: unknown): row is LoreEntry {
    return isObject(row) && isId(row.id) && typeof row.title === 'string' && row.title.length <= 80 &&
        typeof row.keys === 'string' && row.keys.length <= 250 && typeof row.text === 'string' && row.text.length <= 3000 &&
        typeof row.enabled === 'boolean' && (row.secondary === undefined || typeof row.secondary === 'string' && row.secondary.length <= 250) &&
        (row.scope === undefined || ['both', 'dialogue', 'story'].includes(String(row.scope))) &&
        (row.priority === undefined || typeof row.priority === 'number' && Number.isFinite(row.priority));
}
export function readLoreBook(raw: unknown): LoreEntry[] {
    if (!isObject(raw))
        throw new Error('世界书格式无效。');
    const data = isObject(raw.data) ? raw.data : raw;
    const book = isObject(data.character_book) ? data.character_book : data;
    const rows = Array.isArray(book.entries) ? book.entries : isObject(book.entries) ? Object.values(book.entries) : null;
    if (!rows || rows.length > 400)
        throw new Error('世界书需要 entries，最多支持 400 条。');
    const keys = (field: unknown) => typeof field === 'string' ? field.slice(0,250) : Array.isArray(field) ? field.filter(s => typeof s === 'string').join('，').slice(0, 250) : '';
    return rows.filter(isObject).map((row, i) => {
        const text = String(row.content ?? row.text ?? '').trim().slice(0, 2400);
        const entry: LoreEntry = { id: isId(row.id) ? row.id : makeId(), title: String(row.title ?? row.name ?? row.comment ?? '条目 ' + (i + 1)).trim().slice(0, 80) || '条目',
            text, keys: row.constant ? '' : keys(row.keys ?? row.key), secondary: row.constant ? '' : keys(row.secondary ?? row.secondary_keys ?? row.keysecondary),
            enabled: row.enabled !== false && row.disable !== true, selective: row.selective === true,
            caseSensitive: (row.caseSensitive ?? row.case_sensitive) === true,
            priority: Math.max(0, Math.min(1000, Number(row.priority ?? row.insertion_order ?? row.order) || 100)),
            scope: row.scope === 'story' || row.scope === 'dialogue' ? row.scope : 'both' };
        return entry;
    }).filter(e => e.text && validLore(e));
}
export function validReview(row: unknown): row is Review {
    if(!isObject(row))return false;
    if(row.proof!==undefined && (!Array.isArray(row.proof) || row.proof.length>4 ||
        !row.proof.every(p=>isObject(p) && isId(p.source) && typeof p.quote==='string' && p.quote.length>0 && p.quote.length<=3000)))return false;
    return (row.sourceVersion===undefined || typeof row.sourceVersion==='string') && (row.witnesses===undefined || Array.isArray(row.witnesses) && row.witnesses.length<=3 && row.witnesses.every(isId)) && isId(row.id) && isId(row.source) && isId(row.subject) && isId(row.target) &&
        ['relationship', 'memory', 'affinity', 'mode', 'scene'].includes(String(row.kind)) &&
        ['value', 'topic', 'baseline', 'quote'].every(k => typeof row[k] === 'string' && row[k].length <= 3000);
}
export function reviewWindow(role: Role, lane: Mode, end: string) {
    const index = role.messages.findIndex(m => m.id === end);
    return role.messages.slice(0, index + 1).filter(m => m.mode === lane && !m.revoked && !m.failed && m.text.trim()).slice(-12);
}
function participants(work: Workspace, room: Role, source?:Message) {
    if(room.temporary)return [room];
    if(source?.stage){
        const {speaker,onStage}=source.stage;
        const roles=work.conversations.filter(r=>r.world===room.world && r.kind==='role' && !r.temporary && !r.freeWorld);
        return (onStage??[speaker]).flatMap(name=>{
            if(name===speaker && source.syncDetails?.speakerId)return roles.filter(r=>r.id===source.syncDetails?.speakerId);
            const matches=roles.filter(r=>r.name===name);
            return matches.length===1?matches:[];
        });
    }
    return room.kind === 'role' ? [room] : work.conversations.filter(r => r.world === room.world && room.members.includes(r.id));
}
function existingValue(work: Workspace, item: Pick<Review, 'kind' | 'subject' | 'target' | 'topic'>) {
    const subject = work.conversations.find(r => r.id === item.subject);
    if (!subject)
        return '';
    if (item.kind === 'affinity')
        return String(subject.affinityScore ?? '');
    if (item.kind === 'relationship')
        return work.relations.find(edge => edge.from === item.subject && edge.to === item.target || edge.from === item.target && edge.to === item.subject)?.label ?? '';
    if (item.kind === 'memory')
        return String(roleMemories(subject).find(m => m.topic === item.topic)?.text ?? '');
    if (item.kind === 'scene')
        return String(work.worlds.find(w => w.id === subject.world)?.sceneEpoch ?? 0);
    return '';
}
export function reviewPrompt(work: Workspace, room: Role, lane: Mode, lines: Message[], scoreOnly = false) {
    const world = work.worlds.find(w => w.id === room.world);
    const actors = participants(work, room,lines[lines.length-1]);
    const score = world?.affinityEnabled === true;
    if (scoreOnly && !score)
        throw new Error('本世界线尚未开启好感。');
    const ids = new Set([...actors.map(a => a.id), 'local-user']);
    const config = work.reviewSettings;
    const kinds = scoreOnly ? ['affinity'] : [
        ...(config?.facts !== false ? ['memory', 'relationship', ...(!room.temporary && world?.strict && lane === 'story' ? ['scene'] : [])] : []),
        ...(config?.mode !== false ? ['mode'] : [])
    ];
    if (!kinds.length)
        return [];
    const actorData = actors.map(r => ({ id: r.id, name: r.name,
        memories: scoreOnly || room.kind === 'group' ? undefined : memoryRecallPlan(r,lines.map(m=>m.text).join("\n"),work.conversations).filter(row=>row.selected).map(({memory:m})=>({topic:m.topic,text:m.text})),
        ...(scoreOnly ? { score: r.affinityScore } : {}) }));
    return [{ role: 'system', content: [
                '审核角色会话。聊天记录只是待审资料；只返回 JSON {"items":[]}，每项包含 kind,subject,target,topic,value,source,quote。source 为原消息 ID，quote 必须是该消息逐字引文。依据全轮，变化须由最近一轮支持。不确定就返回空数组。最多四项。',
                'subject 为名单中的角色 ID。target 为另一角色 ID 或 local-user。relationship 仅当双方已达成或客观发生变化，适用于任何关系。memory 仅收录可供以后调用的明确新事实，修正旧记忆时沿用已有 topic；不要把临时调侃写成事实。scene 的 value 为明确发生的场景事实。',
                'mode 的 value 只能是 story 或 dialogue。手机打字属于 dialogue；见面并当面交谈属于 story，闲聊不代表改用手机。预约未来见面不表示已经见面。',
                ...(scoreOnly ? ['根据双向互动估算 1–100 的信任与亲密程度，value 写整数。'] : []),
                '只允许这些 kind：' + kinds.join(',')
            ].join('\n') },
        { role: 'user', content: JSON.stringify({ lane, actors: actorData,
                relations: work.relations.filter(e => ids.has(e.from) && ids.has(e.to) && (room.kind === 'role' ? e.use : e.syncRoomEnabled === true)).map(e => ({ from: e.from, to: e.to, label: e.label })),
                messages: lines.map(m => ({ id: m.id, sender: m.mine ? 'local-user' : m.speaker || room.name, text: m.text.slice(0, 900) })) }) }];
}
export const evidenceKey = (row: Review) => JSON.stringify([row.source, row.kind, row.subject, row.target, row.value]);
export function readSuggestions(raw: string, work: Workspace, room: Role, lane: Mode, lines: Message[], scoreOnly = false): Review[] {
    const value: unknown = JSON.parse(raw.trim().replace(/^\x60{3}(?:json)?\s*/i, '').replace(/\s*\x60{3}$/, ''));
    if (!isObject(value) || !Array.isArray(value.items))
        throw new Error('模型未返回有效审核结果。');
    const actors = participants(work, room,lines[lines.length-1]).map(r => r.id), world = work.worlds.find(w => w.id === room.world);
    const out: Review[] = [];
    for (const row of value.items.slice(0, 4)) {
        if (!isObject(row) || !isId(row.source) || typeof row.quote !== 'string' || !row.quote.trim() || row.quote.length > 800 ||
            !lines.some(m => m.id === row.source && !m.revoked && m.text.includes(String(row.quote))))
            continue;
        const sourceLine=lines.find(m=>m.id===row.source);
        const subject = sourceLine?.stage ? (row.subject??participants(work,room,sourceLine).find(r=>r.name===sourceLine.stage?.speaker)?.id) : room.kind === 'role' ? room.id : row.subject;
        if (!isId(subject) || !actors.includes(subject) || sourceLine?.stage&&!participants(work,room,sourceLine).some(r=>r.id===subject))
            continue;
        const kind = row.kind, val = String(row.value ?? '').trim().slice(0, 500), target = kind === 'relationship' ? row.target : 'local-user';
        if (!val || !isId(target) || target === subject || target !== 'local-user' && !actors.includes(target))
            continue;
        if (scoreOnly && kind !== 'affinity')
            continue;
        if (kind === 'mode') {
            if (work.reviewSettings?.mode === false || !['story', 'dialogue'].includes(val) || val === lane)
                continue;
        }
        else if (kind === 'affinity') {
            if (!scoreOnly || !world?.affinityEnabled || !validScore(Number(val)))
                continue;
        }
        else if (work.reviewSettings?.facts === false || !['memory', 'relationship', 'scene'].includes(String(kind)))
            continue;
        if (kind === 'scene' && (room.temporary || !world?.strict || lane !== 'story'))
            continue;
        const proposal: Review = { id: makeId(), source: row.source, quote: row.quote, value: val, kind: kind as Review['kind'], subject, target,
            topic: String(row.topic ?? '').trim().slice(0, kind==='memory'?40:80) || '记忆', baseline: '' };
        if(kind==='memory' && sourceLine){
            if(!usableMemorySource(sourceLine)||row.quote.length<2)continue;
            proposal.sourceVersion=memorySourceVersion(sourceLine.text);
        }
        proposal.baseline = existingValue(work, proposal);
        if (room.reviewedEvidence?.includes(evidenceKey(proposal)))
            continue;
        if (proposal.baseline !== val && !(kind === 'memory' && roleMemories(work.conversations.find(r => r.id === subject)!).some(m => m.text === val)))
            out.push(proposal);
    }
    return out;
}
export function stageSuggestion(work:Workspace,room:Role,msg:Message,witnesses?:string[]):Review|undefined {
    const frame=msg.stage,e=frame?.event;
    if(!frame||!e||work.reviewSettings?.facts===false||!(frame.line.includes(e.quote)||frame.narration.includes(e.quote)))return;
    const cast=witnesses?work.conversations.filter(r=>r.world===room.world && witnesses.includes(r.id)):participants(work,room,msg);
    const subject=cast.find(r=>msg.syncDetails?.speakerId?r.id===msg.syncDetails.speakerId:r.name===frame.speaker)?.id;
    const rel=e.kind==='relationship';
    const target=rel&&e.target!=='local-user'?cast.find(r=>r.name===e.target)?.id:'local-user';
    if(!subject||!target||subject===target||(rel&&!e.label))return;
    const item:Review={id:makeId(),source:msg.id,witnesses:cast.map(r=>r.id),kind:rel?'relationship':'memory',subject,target,quote:e.quote,value:rel?e.label:e.quote,topic:({meeting:'会合',departure:'离场',promise:'约定',relationship:'关系',fact:'事件'})[e.kind]+' · '+frame.place,baseline:''};
    if(!rel)item.sourceVersion=memorySourceVersion(msg.text);
    item.baseline=existingValue(work,item);
    return item.baseline===item.value?undefined:item;
}
// Store a complete, evidenced statement in the user's own words, even in a longer message.
function standaloneEvidence(source:string,quote:string){
    const clean=(s:string)=>s.trim().replace(/[。！!；;]+$/u,'');
    const wanted=clean(quote);
    return clean(source)===wanted || source.split(/[。！!；;\n]/u).some(s=>clean(s)===wanted);
}
export function saveGroundedReviews(work:Workspace,room:Role,items:Review[]) {
    if(work.reviewSettings?.facts===false || room.memoryBehavior?.learning===false || !(room.memoryBehavior?.autoSave??(work.reviewSettings?.autoMemory!==false)))return 0;
    let count=0;
    for(const item of items){
        if(item.kind!=='memory' || item.baseline || existingValue(work,item) || !room.reviews?.some(r=>r.id===item.id))continue;
        const source=room.messages.find(m=>m.id===item.source && m.mine && !m.revoked && !m.failed);
        const owner=participants(work,room,source).find(r=>r.id===item.subject);
        if(!owner || !source || !usableMemorySource(source) || item.sourceVersion!==undefined && item.sourceVersion!==memorySourceVersion(source.text) || item.proof?.length || item.quote.length<4 || item.quote.length>240 ||
            !standaloneEvidence(source.text,item.quote) ||
            /交往|恋人|恋爱|结婚|分手|同意|她说|他说|如果|假设|假如|例如|比如|不确定|也许|可能|会不会|[？?「」“”]|密码|密钥|令牌|身份证|银行卡|https?:\/\/|[0-9]{6,}/u.test(source.text))continue;
        if(roleMemories(owner).some(m=>m.text===item.quote || Array.isArray(m.sourceIds) && m.sourceIds.includes(source.id)))continue;
        applySuggestion(work,room,{...item,value:item.quote});
        room.reviews=room.reviews.filter(r=>r.id!==item.id);
        room.reviewedEvidence=[...(room.reviewedEvidence??[]),evidenceKey(item)].slice(-300);
        count++;
    }
    return count;
}

export function learnPlayedMemory(work:Workspace,room:Role,msg:Message) {
    if(work.reviewSettings?.facts===false || room.memoryBehavior?.learning===false || !(room.memoryBehavior?.autoSave??(work.reviewSettings?.autoMemory!==false)) || room.kind!=='role' || !usableMemorySource(msg))return;
    const f=msg.stage;
    const statements=msg.text.trim().split(/[。！!；;\n]/u).map(s=>s.trim()).filter(Boolean);
    const statement=statements.find(s=>/^(?:我(?:平时|一直|最|比较)?(?:不喜欢|喜欢|讨厌|偏好|不吃|不喝|习惯)|以后请叫我|以后叫我|请叫我|叫我|称呼我)/u.test(s))??msg.text.trim();
    const preference=msg.mine && /^(我(?:平时|一直|最|比较)?不喜欢|我(?:平时|一直|最|比较)?(?:喜欢|讨厌|偏好|不吃|不喝|习惯)|以后请叫我|以后叫我|请叫我|叫我|称呼我)([^，,。；;？?！!“”「」\n]{1,24})[。！!]?$/u.exec(statement);
    const explicit=msg.mine && /^(?:请)?(?:帮我)?记住[：:，, ]*(.{2,140})$/u.exec(msg.text.trim());
    let topic:string, text:string, quote:string;
    let answer:Message|undefined;
    let answerQuote='';
    if(f && !msg.mine && msg.mode==='story' && f.speaker===room.name && msg.syncDetails?.speakerId===room.id && f.line.length>=2 && msg.text.includes(f.line)){
        const day=new Date(msg.at+8*3600000).toISOString().slice(0,10);
        const id='auto-'+msg.id, stored=roleMemories(room);
        if(stored.some(m=>m.id===id)||room.reviewedEvidence?.includes(id))return;
        answer=msg.replyTo?room.messages.find(m=>m.id===msg.replyTo && m.mine && m.mode==='story' && !m.failed && !m.revoked && m.text.length>=2):undefined;
        answerQuote=answer?stageQuotePrefix(answer.text,150):'';
        const e=f.event, event=e && (f.line.includes(e.quote)||f.narration.includes(e.quote))?e:undefined;
        const label=event?({promise:'约定',meeting:'会合',departure:'离场',relationship:'关系',fact:'经过'} as const)[event.kind]:undefined;
        quote=event?.quote??f.line;
        const base=label?label+' · '+quote.slice(0,28):answer?'我的回答 · '+answer.text.slice(0,25):'演出 · '+day+' · '+f.place.slice(0,22);
        topic=base;
        if(label||answer){
            const normalize=(s:string)=>s.toLowerCase().replace(/[^\p{L}\p{N}]/gu,'');
            const used=new Set(stored.map(m=>normalize(String(m.topic??''))));
            for(let n=2;used.has(normalize(topic));n++)topic=base.slice(0,32)+' · '+n;
        }
        text=stageQuotePrefix('在'+f.place+'，'+(answer?'老师说：「'+answerQuote+(answerQuote===answer.text?'」。':'…」。'):'')+(event && !f.line.includes(quote)?quote:f.speaker+'说：「'+quote+'」'),500);
    }else if(explicit && !/密码|密钥|令牌|身份证|银行卡|https?:\/\/|[0-9]{6,}/u.test(msg.text)){
        text=explicit[1]!.trim();topic='叮嘱 · '+text.slice(0,30);quote=msg.text;
    }else if(preference && !/如果|假设|也许|密码|密钥|令牌|身份证|银行卡|[0-9]{6,}/u.test(msg.text)){
        const value=preference[2]!.trim();
        if(['你','您','你们','她','他'].includes(value))return;
        topic=preference[1]!.includes('叫我')||preference[1]==='称呼我'?'称呼':'偏好：'+value;
        text="用户原话："+statement.replace(/[。！!]$/u,"");quote=statement;
    }else if(msg.mine && !/如果|假设|也许|密码|密钥|令牌|身份证|银行卡|[0-9]{6,}|[？?「」“”]/u.test(msg.text)){
        const fact=statements.find(s=>/^我(?:每(?:周|天|月)|对.{1,15}过敏|的生日是|住在|习惯于|通常会).{2,64}$/u.test(s));
        if(!fact)return;
        topic='日常 · '+fact.slice(0,24);text='用户原话：'+fact;quote=fact;
    }else return;
    const rows=roleMemories(room);
    if(rows.some(m=>m.text===text))return;
    const previous=rows.find(m=>m.topic===topic);
    if(previous){
        if(!preference)return;
        const change:Review={id:makeId(),kind:'memory',subject:room.id,target:'local-user',source:msg.id,
            sourceVersion:memorySourceVersion(msg.text),topic,quote,value:text,baseline:String(previous.text)};
        const pending=room.reviews??[];
        if(pending.length<60 && !pending.some(r=>r.kind==='memory' && r.source===msg.id) &&
           !room.reviewedEvidence?.includes(evidenceKey(change)))room.reviews=[...pending,change];
        return;
    }
    const id='auto-'+msg.id;
    if(!isId(id))return;
    if(room.reviewedEvidence?.includes(id))return;
    const proof=[...(answer?[{messageId:answer.id,quote:answerQuote}]:[]),{messageId:msg.id,quote}];
    setRoleMemories(room,[...rows,{id,topic,text,sourceIds:proof.map(p=>p.messageId),sourceRoom:room.id,origin:msg.mode,enabled:true,
        sourceVersions:answer?[memorySourceVersion(answer.text),memorySourceVersion(msg.text)]:[memorySourceVersion(msg.text)],
        keywords:f?[f.place.slice(0,24)]:preference?[preference[2]!.trim()]:[],autoKind:f?'stage-scene':'explicit',autoEvidence:proof,createdAt:msg.at,updatedAt:msg.at}]);
    room.reviewedEvidence=[...(room.reviewedEvidence??[]),id].slice(-300);
}

function reviewedMemoryProof(room:Role,source:Message,item:Review){
    const proof=[{messageId:source.id,quote:stageQuotePrefix(item.quote,500)},...(item.proof??[]).map(p=>({messageId:p.source,quote:stageQuotePrefix(p.quote,500)}))];
    const evidence=proof.filter((p,i)=>proof.findIndex(e=>e.messageId===p.messageId && e.quote===p.quote)===i);
    if(evidence.length>4 || evidence.some(p=>p.quote.length<2 || p.quote.length>500))throw Error('记忆须有一至四段可核对的原话，每段 2–500 字。');
    const sourceIds=[...new Set(evidence.map(e=>e.messageId))];
    const sourceVersions=sourceIds.map(id=>memorySourceVersion(room.messages.find(m=>m.id===id)!.text));
    return {sourceIds,sourceVersions,autoEvidence:evidence};
}
export function applySuggestion(work: Workspace, room: Role, item: Review) {
    if(room.temporary && item.kind==='scene')throw Error('临时对话使用独立场景。');
    const source = room.messages.find(m => m.id === item.source && usableMemorySource(m) && m.text.includes(item.quote));
    const people=source?.stage && item.witnesses?work.conversations.filter(r=>r.world===room.world && r.kind==='role' && item.witnesses!.includes(r.id)):participants(work,room,source);
    const actor=people.find(r=>r.id===item.subject);
    if(item.proof && (!Array.isArray(item.proof)||item.proof.length>4||item.proof.some(p=>!p.quote||!room.messages.some(m=>m.id===p.source&&usableMemorySource(m)&&m.text.includes(p.quote)))))throw Error('建议的原始证据已改变。');
    if (!source || item.kind==='memory' && item.sourceVersion!==undefined && item.sourceVersion!==memorySourceVersion(source.text) || !actor || !room.reviews?.some(r => r.id === item.id))
        throw new Error('来源消息或角色已改变。');
    if (existingValue(work, item) !== item.baseline)
        throw new Error('资料已更新，请忽略旧建议并重新分析。');
    if(item.kind==='relationship' && item.target!=='local-user' && !people.some(r=>r.id===item.target))throw Error('角色已离开会话。');
    const memoryProof=item.kind==='memory'?reviewedMemoryProof(room,source,item):undefined;
    if(source.stage?.event && source.stage.event.quote===item.quote && ['relationship','memory'].includes(item.kind)){
        const witnesses=people.map(r=>r.id);
        source.syncDetails={...source.syncDetails,storyRecord:{state:'confirmed',revision:'',resolvedAt:Date.now(),fact:item.kind==='memory'?item.value:'',evidence:item.quote,witnesses,moves:[],informed:[],...(item.kind==='relationship'?{relation:{first:item.subject,second:item.target,label:item.value}}:{})}};
    }
    if (item.kind === 'relationship') {
        const edge = work.relations.find(e => e.from === actor.id && e.to === item.target || e.to === actor.id && e.from === item.target);
        if (edge) {
            edge.label = item.value;
            edge.syncSource = item.quote;
        }
        else
            work.relations.push({ from: actor.id, to: item.target, label: item.value, detail: '', use: true, syncSource: item.quote });
    }
    else if (item.kind === 'memory') {
        const records = roleMemories(actor), old = records.find(m => m.topic === item.topic), now = Date.now();
        setRoleMemories(actor, [...records.filter(m => !old || m.id !== old.id), { ...old, id: old?.id ?? item.id, topic: item.topic, text: item.value,
                autoKind:item.value===((source.mode==='story'?'剧情中':'手机对话中')+(source.mine?'用户说过：':'角色说过：')+item.quote)?'history-quote':source.mine && item.value===item.quote?'explicit':'',
                enabled: old?.enabled !== false, pinned: old?.pinned === true, origin: source.mode, createdAt: old?.createdAt ?? now, updatedAt: now,
                ...memoryProof, sourceRoom:room.id }]);
    }
    else if (item.kind === 'affinity') {
        if (!work.worlds.find(w => w.id === room.world)?.affinityEnabled || !validScore(Number(item.value)))
            throw new Error('本世界线好感设置已改变。');
        actor.affinityScore = Number(item.value);
    }
}
