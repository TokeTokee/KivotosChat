import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
const html=readFileSync(new URL('../../src-tauri/src/chat-panel.html',import.meta.url),'utf8');
const body=html.slice(html.indexOf('function createConsoleDelivery('),html.indexOf('function apply(next)'));
const create=new Function('fail',body+';return createConsoleDelivery')(e=>{throw e});
function fixture() {
    let task, delay, handled=false;
    const events=[];
    const delivery=create(()=>{},name=>{
        events.push(name);
        delivery.report('buttonAck',{name,handled});
    },(fn,ms)=>{task=fn;delay=ms;return 1},()=>{task=undefined});
    return {delivery, events, accept(){handled=true}, delay(){return task && delay},tick(){const work=task;task=undefined;work?.()}};
}
const open={id:'card',label:'菜单',fallback:'脚本',epoch:1};
test('late registration, runtime rename and successful toggle acknowledged once',()=>{
    const f=fixture(); f.delivery.report('consoleButtons',['菜单']);f.delivery.open(open);
    assert.equal(f.delay(),300);f.tick();assert.equal(f.delay(),800);
    f.delivery.report('consoleButtons',['控制台']);f.accept();f.tick();f.tick();
    assert.deepEqual(f.events,['button:card:菜单','button:card:菜单','button:card:控制台']);
    assert.equal(f.delay(),undefined);
});
test('close cancels delivery, ignores stale opens, next epoch delivers once',()=>{
    const f=fixture();f.delivery.report('consoleButtons',[]);f.delivery.open(open);
    f.delivery.close(2);f.tick();f.delivery.open(open);assert.equal(f.events.length,1);
    f.accept();f.delivery.open({...open,epoch:3});f.tick();assert.deepEqual(f.events,Array(2).fill('button:card:脚本'));
});
test('unhandled delivery stops at the third retry',()=>{
    const f=fixture();f.delivery.report('consoleButtons',['一']);f.delivery.open(open);
    for(const delay of [300,800,1500]){assert.equal(f.delay(),delay);f.tick()}
    assert.equal(f.delay(),undefined);assert.equal(f.events.length,4);
});
