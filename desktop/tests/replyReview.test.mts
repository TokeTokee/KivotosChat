import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {appendRecord,clampReviewRetries,defaultPhrases,matchedPhrase,plainChatText,runWithRefusalRetry,type ReplyRecord} from '../src/replyReview.ts';
test('unwrap only complete object replies with non-empty strings',()=>{
    for(const text of [' hi ','{"response":','["ok"]','{"message":1}','{"message":" "}'])assert.equal(plainChatText(text),text);
    assert.equal(plainChatText(' {"response":"A","message":"B"} '),'A');
    assert.equal(plainChatText('{"response":2,"message":"B"}'),'B');
});
test('phrase detection respects Unicode, provider termination and literal custom phrases',()=>{
    const config={enabled:true,maxRetries:1,minChars:600,phrases:[...defaultPhrases,'[+*']};
    for(const phrase of ['我无法','AS AN AI','作为一个AI','[+*'])assert.ok(matchedPhrase(phrase,' STOP ',config));
    for(const reason of ['length','max_tokens','max_output_tokens','content_filter',''])assert.equal(matchedPhrase('我无法',reason,config),undefined);
    assert.ok(matchedPhrase('🌙'.repeat(196)+'我无法'+'x'.repeat(700),'stop',config));
    assert.equal(matchedPhrase('🌙'.repeat(200)+'我无法'+'x'.repeat(700),'stop',config),undefined);
    assert.equal(matchedPhrase('我无法','stop',{...config,enabled:false}),undefined);
});
test('auto-retry resends up to user limit, records each refusal and stops on cancel or success',async()=>{
    assert.equal(clampReviewRetries(-2),0);assert.equal(clampReviewRetries(9),5);assert.equal(clampReviewRetries(Number.NaN),1);
    const base={enabled:true,maxRetries:2,minChars:600,phrases:[...defaultPhrases]};
    const logged:ReplyRecord[]=[],notified:number[]=[];
    let calls=0;
    const ok=await runWithRefusalRetry(base,()=>true,async()=>{
        calls++;
        return {text:calls===1?'我无法协助这个请求':'正常回复正文',finishReason:'stop',model:'m',promptBytes:42};
    },{onRefused:r=>logged.push(r),onBeforeRetry:i=>notified.push(i)});
    assert.equal(ok.ok,true);assert.equal(ok.ok&&ok.text,'正常回复正文');assert.equal(calls,2);
    assert.equal(logged.length,1);assert.equal(logged[0].attempt,1);assert.deepEqual(notified,[1]);

    const exhaustedLog:ReplyRecord[]=[];let exhaustedCalls=0;
    const exhausted=await runWithRefusalRetry(base,()=>true,async()=>{
        exhaustedCalls++;return {text:'抱歉，我不能提供这个内容',finishReason:'stop',model:'m',promptBytes:10};
    },{onRefused:r=>exhaustedLog.push(r)});
    assert.equal(exhausted.ok,false);assert.equal(exhaustedCalls,3);assert.deepEqual(exhaustedLog.map(r=>r.attempt),[1,2,3]);

    let zeroCalls=0;
    const zero=await runWithRefusalRetry({...base,maxRetries:0},()=>true,async()=>{
        zeroCalls++;return {text:'我无法满足',finishReason:'stop',model:'m',promptBytes:10};
    },{onRefused(){}});
    assert.equal(zero.ok,false);assert.equal(zeroCalls,1);

    let alive=true,cancelCalls=0;
    const cancelled=await runWithRefusalRetry(base,()=>alive,async()=>{
        cancelCalls++;return {text:'我无法协助',finishReason:'stop',model:'m',promptBytes:10};
    },{onRefused(){},onBeforeRetry(){alive=false}});
    assert.equal(cancelled.ok,false);assert.equal(!cancelled.ok&&cancelled.cancelled,true);assert.equal(cancelCalls,1);

    let filterCalls=0;
    const filtered=await runWithRefusalRetry(base,()=>true,async()=>{
        filterCalls++;return {text:'我无法协助',finishReason:'content_filter',model:'m',promptBytes:10};
    },{onRefused(){}});
    assert.equal(filtered.ok,true);assert.equal(filterCalls,1);
});
test('a room retains its latest fifty refusal records',()=>{
    const row={at:1,model:'x',finishReason:'stop',matched:'我无法',text:'我无法',promptBytes:17,attempt:1};
    let rows:typeof row[]=[];for(let at=0;at<51;at++)rows=appendRecord(rows,{...row,at});
    assert.equal(rows.length,50);assert.equal(rows[0].at,1);assert.equal(rows[49].at,50);
});
test('role offline indicator requires an active remote backend',()=>{
    assert.match(readFileSync(new URL('../src/RemoteBackendControls.vue',import.meta.url),'utf8'),/role\.remoteBackend && offlineRole\[role\.id\] && !role\.remoteBackend\.fallback/);
});
