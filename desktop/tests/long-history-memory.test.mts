import assert from 'node:assert/strict';
import {test} from 'node:test';
import {emptyWorkspace,newRole,branchWorld,roleMemories,setRoleMemories,messagePrompt,type Message} from '../src/model.ts';
import {applySuggestion,learnPlayedMemory,validReview} from '../src/conversationReview.ts';
import {memoryRecallPlan,memoryEvidenceCurrent,memorySourceVersion} from '../src/memoryRecall.ts';
import {historyBatches,mergeHistoryBatch} from '../src/historyMemory.ts';
import {phoneHandoff} from '../src/phoneHandoff.ts';

function fixture(){
    const work=emptyWorkspace(), role=newRole('base','向导');
    work.conversations.push(role);
    return {work,role};
}
function phone(id:string,text:string,at=1):Message{return {id,text,at,mode:'dialogue',mine:true};}

test('an explicit preference reversal becomes reviewable, stops the old recall and cannot commit a stale quote',()=>{
    const {work,role}=fixture();
    const old=phone('old','我喜欢香菜。'), now=phone('new','我不喜欢香菜！',2);
    role.messages.push(old);learnPlayedMemory(work,role,old);
    role.messages.push(now);learnPlayedMemory(work,role,now);learnPlayedMemory(work,role,now);
    assert.equal(role.reviews?.length,1);
    const change=role.reviews![0]!;
    assert.equal(roleMemories(role).length,1);
    assert.match(memoryRecallPlan(role,'晚饭想吃香菜')[0]!.reason,/待审核/);
    now.text+='刚才是开玩笑的。';
    assert.equal(memoryRecallPlan(role,'晚饭想吃香菜')[0]?.selected,true);
    assert.throws(()=>applySuggestion(work,role,change));
    assert.equal(roleMemories(role)[0]?.text,'用户原话：我喜欢香菜');
    now.text='我不喜欢香菜！';
    applySuggestion(work,role,change);role.reviews=[];
    assert.equal(roleMemories(role)[0]?.text,'用户原话：我不喜欢香菜');
    assert.equal(memoryRecallPlan(role,'香菜')[0]?.selected,true);
    now.revoked=true;
    assert.equal(memoryRecallPlan(role,'香菜')[0]?.reason,'原文依据已变化');
});

test('long history prompt and inspector agree on an old food preference and exclude unrelated recent memories',()=>{
    const {work,role}=fixture();
    const noise=Array.from({length:220},(_,i)=>({id:'n'+i,text:'noise'+i,topic:'n'+i,updatedAt:i+2}));
    const rare={id:'rare',topic:'调味',text:'晚饭不放香菜。',keywords:['香菜'],updatedAt:1};
    setRoleMemories(role,[rare,...noise]);
    role.messages=Array.from({length:300},(_,i)=>phone('m'+i,'最近天气怎样',i+1));
    role.messages.push(phone('question','香菜可以吗？',301));
    let recalled='';
    const request=messagePrompt(work,role,'dialogue','question',false,undefined,false,(s,rows)=>{
        recalled=s;assert.deepEqual(rows.filter(r=>r.selected).map(r=>r.memory.id),['rare']);
    });
    assert.match(recalled,/不放香菜/);
    assert.match(request[0]!.content,/不放香菜/);assert.doesNotMatch(request[0]!.content,/noise219/);
    assert.equal(memoryRecallPlan(role,'彗星').filter(r=>r.selected).length,0);
    assert.equal(memoryRecallPlan(role,'还记得什么').filter(r=>r.selected).length,3);
    for(const n of noise.slice(-8))Object.assign(n,{pinned:true});
    setRoleMemories(role,[rare,...noise]);
    const selected=memoryRecallPlan(role,'香菜').filter(r=>r.selected);
    assert.ok(selected.length<=8 && selected.slice(0,5).some(r=>r.memory.id==='rare'));
});

test('history spans include adjacent corrections verbatim and stop being used when source wording changes',()=>{
    const {work,role}=fixture();
    role.messages=[phone('m','收到。收到。  周五去书店。\n改到周六。')];
    const batch=historyBatches(role,60)[0]!;
    const merge=(s:object)=>mergeHistoryBatch(work,role,batch,JSON.stringify({memories:[{n:1,topic:'还书约定',...s}]}));
    assert.equal(merge({s:1,end:4}).unverified,1);assert.equal(merge({end:3}).unverified,1);
    assert.equal(merge({s:2,end:4}).saved,1);
    assert.equal(roleMemories(role)[0]?.autoEvidence?.[0]?.quote,'收到。  周五去书店。\n改到周六。');
    assert.match(memoryRecallPlan(role,'还书约定')[0]!.reason,/相关|命中/);
    role.messages[0]!.text+='最新安排是取消。';
    assert.equal(memoryRecallPlan(role,'还书约定')[0]!.reason,'原文依据已变化');
});

test('edited passages can be organized again under the same topic after an in-flight result is discarded',()=>{
    const {work,role}=fixture();
    const msg=phone('m','周五去书店。');
    role.messages=[msg];
    const selection=JSON.stringify({memories:[{n:1,s:1,topic:'还书约定'}]});
    const batch=historyBatches(role,60)[0]!;
    assert.equal(mergeHistoryBatch(work,role,batch,selection).saved,1);
    msg.text+='改到周六。';
    assert.equal(mergeHistoryBatch(work,role,batch,selection).saved,0);
    const changed=JSON.stringify({memories:[{n:1,s:1,end:2,topic:'还书约定'}]});
    assert.equal(mergeHistoryBatch(work,role,historyBatches(role,60)[0]!,changed).pending,1);
    applySuggestion(work,role,role.reviews![0]!);
    assert.match(roleMemories(role)[0]!.text,/改到周六/);
    assert.equal(memoryRecallPlan(role,'还书约定')[0]?.selected,true);
});

test('a guest memory is checked in the originating room and world after a reload',()=>{
    const {work,role}=fixture(), guest=newRole('base','向导'), other=newRole('parallel','向导');
    const source=phone('m','我周五带上借书证。');
    guest.messages=[source];
    const memory={id:'books',text:'周五还书',topic:'还书约定',origin:'dialogue',autoKind:'',
        sourceRoom:guest.id,sourceIds:['m'],sourceVersions:[memorySourceVersion(source.text)],autoEvidence:[{messageId:'m',quote:'带上借书证'}]};
    setRoleMemories(role,[memory]);
    role.messages=[{...source}];work.conversations.push(guest);
    const stored=JSON.parse(JSON.stringify(work));
    assert.equal(memoryRecallPlan(stored.conversations[0],'还书约定',stored.conversations)[0]?.selected,true);
    assert.equal(memoryEvidenceCurrent(other,memory,undefined,work.conversations),false);
    source.text='以前我周五带上借书证。现在不用了。';
    assert.equal(memoryRecallPlan(role,'还书约定',work.conversations)[0]?.selected,false);
    const legacy={...memory,sourceVersions:undefined};
    assert.equal(memoryEvidenceCurrent(role,legacy,undefined,work.conversations),true);
    source.revoked=true;
    assert.equal(memoryEvidenceCurrent(role,legacy,undefined,work.conversations),false);
});

test('two older bookmarks remain available after hundreds of phone messages',()=>{
    const {role}=fixture();
    role.messages=Array.from({length:421},(_,i)=>({...phone('m'+i,'日常'+i,i+1),favorite:[1,2,3].includes(i)}));
    assert.deepEqual(phoneHandoff(role,true).rows.map(m=>m.id),['m2','m3','m417','m418','m419','m420']);
    assert.deepEqual(phoneHandoff(role,false).rows,[]);
});

test('world branches copy evidence into their own rooms and a knowledge-only branch excludes revoked facts',()=>{
    const {work,role}=fixture();
    const origin=newRole('base','搭档');
    work.conversations.push(origin);
    origin.messages=[phone('src','晚饭去书店旁边。')];
    const evidence={id:'dinner',topic:'晚饭约定',text:'去书店旁边吃晚饭',origin:'dialogue',
        sourceRoom:origin.id,sourceIds:['src'],sourceVersions:[memorySourceVersion(origin.messages[0]!.text)],
        autoEvidence:[{messageId:'src',quote:'晚饭去书店旁边。'}]};
    setRoleMemories(role,[evidence]);
    const remap=new Map<string,string>();
    branchWorld(work,'完整分支',true,true,true,remap);
    const copy=work.conversations.find(r=>r.id===remap.get(role.id))!;
    const peer=work.conversations.find(r=>r.id===remap.get(origin.id))!;
    assert.equal(roleMemories(copy)[0]?.sourceRoom,peer.id);
    origin.messages[0]!.revoked=true;
    assert.equal(memoryRecallPlan(copy,'晚饭约定',work.conversations)[0]?.selected,true);
    work.selectedWorld='base';
    const without=new Map<string,string>();
    branchWorld(work,'只继承知识',true,false,true,without);
    assert.deepEqual(roleMemories(work.conversations.find(r=>r.id===without.get(role.id))!),[]);
});
test('older review data without stamps remains readable and invalid supporting passages are excluded on import',()=>{
    const item={id:'x',kind:'memory',topic:'饮品',source:'m',quote:'喜欢茶',value:'喜欢茶',baseline:'',subject:'guide',target:'local-user'};
    assert.equal(validReview(item),true);
    assert.equal(validReview({...item,proof:{source:'m'}}),false);
    assert.equal(validReview({...item,proof:[null]}),false);
    assert.equal(validReview({...item,proof:[{source:'m',quote:'喜欢茶'}]}),true);
});
