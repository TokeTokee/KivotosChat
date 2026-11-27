import assert from 'node:assert/strict';
import { createCipheriv, createDecipheriv, createHash, createHmac, randomBytes, randomUUID } from 'node:crypto';
import { mkdir, readFile, readdir, stat, writeFile } from 'node:fs/promises';
import { createSocket } from 'node:dgram';
import { createConnection } from 'node:net';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { join } from 'node:path';
import { setTimeout as pause } from 'node:timers/promises';

const [port, profile, phase] = process.argv.slice(2);
const lanPort = Number(process.env.KIVOTOS_SYNC_TEST_PORT ?? 18766);
const wait = async (description, get, limit = 26000) => {
  const until = Date.now() + limit;
  let error;
  while (Date.now() < until) {
    try { const value = await get(); if (value) return value; }
    catch (cause) { error = cause; }
    await pause(180);
  }
  throw new Error('Timed out: ' + description + (error ? ' · ' + error : ''));
};
const page = await wait('WebView', async () => {
  const pages = await fetch('http://127.0.0.1:' + port + '/json/list').then(r => r.json());
  return pages.find(p => p.title === 'KivotosChat' && p.type === 'page');
});
const ws = new WebSocket(page.webSocketDebuggerUrl);
await new Promise((done, fail) => {
  ws.addEventListener('open', done, { once: true });
  ws.addEventListener('error', fail, { once: true });
});
let nonce = 1;
const callbacks = new Map();
ws.onmessage = ({ data }) => {
  const msg = JSON.parse(data);
  callbacks.get(msg.id)?.(msg);
  callbacks.delete(msg.id);
};
const evaluate = async expression => {
  const id = nonce++;
  const pending = new Promise(resolve => callbacks.set(id, resolve));
  ws.send(JSON.stringify({ id, method: 'Runtime.evaluate', params: { expression, returnByValue: true, awaitPromise: true } }));
  const reply = await Promise.race([pending, pause(15000, undefined, { ref: false })]);
  if (!reply || reply.error || reply.result.exceptionDetails) throw new Error(JSON.stringify(reply));
  return reply.result.result.value;
};
async function pressKey(key,virtualCode){
  for(const type of ['rawKeyDown','keyUp']){
    const id=nonce++;
    const pending=new Promise(resolve=>callbacks.set(id,resolve));
    ws.send(JSON.stringify({id,method:'Input.dispatchKeyEvent',params:{type,key,code:key,windowsVirtualKeyCode:virtualCode}}));
    const response=await Promise.race([pending,pause(5000,null,{ref:false})]);
    assert.ok(response && !response.error);
  }
}
const click = text => wait(text, () => evaluate(`(() => { const button = [...document.querySelectorAll("button")].find(x => x.getClientRects().length && !x.disabled && (x.textContent.trim() === ${JSON.stringify(text)} || x.getAttribute("aria-label") === ${JSON.stringify(text)})); if (!button) return false; button.click(); return true; })()`));
const text = substring => evaluate('document.body.innerText.includes(' + JSON.stringify(substring) + ')');
const hash = data => createHash('sha256').update(data).digest('hex');
const code = async () => evaluate('document.querySelector("input[aria-label=配对码]")?.value');
const resetInput = value => evaluate(`(() => {
  const input = document.querySelector('input[aria-label="清除确认码"]');
  input.value = ${JSON.stringify(value)};
  input.dispatchEvent(new Event('input', { bubbles: true }));
  return true;
})()`);

  async function discover(secretKey) {
    const challenge = randomBytes(16).toString('hex');
    const mac = direction => createHmac('sha256', secretKey).update(direction + ':' + challenge).digest('hex');
    const udp = createSocket('udp4');
    try {
      const result = await new Promise((resolve, reject) => {
        const timeout = setTimeout(() => resolve(null), 600);
        udp.once('error', error => { clearTimeout(timeout); reject(error); });
        udp.once('message', bytes => { clearTimeout(timeout); resolve(bytes.toString()); });
        udp.send(Buffer.from('KIVOTOS-FIND-1 ' + challenge + ' ' + mac('find')), lanPort, '127.0.0.1');
      });
      if (result !== null) assert.equal(result, 'KIVOTOS-HERE-1 ' + mac('here'));
      return result !== null;
    } finally { udp.close(); }
  }

try {
  if (!['prepare-restart','android-peer','group-delivery'].includes(phase)) await wait('welcome', () => text('We can fix that'));
  await click('连接手机');
  if (phase === 'prepare-restart') {
    await click('同步概览');await click('暂停同步');
    await wait('pause persisted', () => text('同步已暂停'));
    console.log(JSON.stringify({pausedForRestart:true}));
    process.exit(0);
  }
  if (phase==='restore-offline'||phase==='restore-online'){
    await click('连接设置');await click('手动配对与恢复');
    const secret=await wait('restored key',code);
    assert.equal(hash(secret),await readFile(join(profile,'pair-proof.txt'),'utf8'));
    const key=Buffer.from(hash('kivotos-lan-v1:'+secret),'hex');
    if(phase==='restore-offline'){
      await click('同步概览');
      await wait('resume control restored',()=>evaluate('[...document.querySelectorAll("button")].some(b=>b.getClientRects().length && b.innerText.trim()==="继续同步")'));
      assert.equal(await discover(key),false);
      await click('继续同步');await wait('listener resumed after restart',()=>discover(key));
      await wait('resume saved',()=>evaluate('[...document.querySelectorAll("button")].some(b=>!b.disabled&&b.innerText.trim()==="暂停同步")'));
    }else{
      await wait('listener started automatically',()=>discover(key));
      assert.equal(await discover(randomBytes(32)),false);
      console.log(JSON.stringify({restartedWithSamePair:true,automaticAuthenticatedDiscovery:true,wrongKeyIgnored:true}));
    }
    process.exit(0);
  }
  if (phase === 'restart-reset') {
    await click('连接设置'); await click('手动配对与恢复');
    const restored = await wait('persisted pair code after restart', code);
    assert.equal(hash(restored), await readFile(join(profile, 'pair-proof.txt'), 'utf8'));
    await click('同步概览');
    await wait('pause survives restart', () => text('同步已暂停'));
    await click('继续同步');
    await wait('listener restarted', () => text('电脑已准备好'));
    await click('文件与数据'); await evaluate('document.querySelector(".sync-fold summary").click()'); await click('清除所有数据');
    await wait('local data dialog', () => text('请输入下面的文字 1568'));
    await resetInput('1567');
    assert.equal(await evaluate('[...document.querySelectorAll("button")].find(b => b.textContent.trim() === "确认清除").disabled'), true);
    await resetInput('1568');
    await evaluate('setTimeout(() => [...document.querySelectorAll("button")].find(b => b.textContent.trim() === "确认清除").click(), 100); true');
    await wait('app database removed', async () => !(await stat(join(profile, 'workspace-v1.json')).then(() => true, () => false)));
    await wait('local sync removed', async () => !(await stat(join(profile, 'device-sync')).then(() => true, () => false)));
    assert.equal(await readFile(join(profile, '..', 'external-export.txt'), 'utf8'), 'backup kept');
    console.log(JSON.stringify({ restartedWithSamePair: true, wrongCodeBlocked: true, localDataCleared: true, externalBackupKept: true }));
    process.exit(0);
  }
  await click('连接设置'); await click('Plus');
  if(phase==='group-delivery'){
    await click('保存档位');
    await click('手动配对与恢复');
    const pair=hash('kivotos-pair-v1:'+await wait('pairing code',code));
    const folder=join(profile,'..','role-shared'),settings=join(profile,'assistant-workspace',pair,'.settings');
    await mkdir(folder,{recursive:true});await mkdir(settings,{recursive:true});
    await writeFile(join(settings,'group-fixture.json'),JSON.stringify(folder));
    const created=Date.now(),batchId=randomUUID(),rows=[];
    await mkdir(join(profile,'device-files'),{recursive:true});
    for(const [idx,[name,body]] of [['角色名字.txt','阿罗娜、普拉娜'],['地点.txt','集合地点在西门']].entries()){
      const id=randomUUID();rows.push({id,name,size:Buffer.byteLength(body),digest:hash(body),room:'group-fixture',mode:'dialogue',owner:'desktop',ready:true,published:true,created:created+idx,batchIndex:idx,batchId});
      await writeFile(join(profile,'device-files',id+'.blob'),body);
    }
    await writeFile(join(profile,'device-sync','sync_files_'+pair),JSON.stringify(rows));
    await click('返回消息'); await click('打开什亭之匣的聊天');
    await wait('two material cards',()=>evaluate("document.querySelectorAll('.message-list .sync-file-card').length===2"));
    await evaluate("(()=>{const f=document.querySelector('.composer textarea');f.value='做一个word用给出的材料';f.dispatchEvent(new Event('input',{bubbles:true}));f.focus();return true})()");
    await pressKey('Enter',13);
    await wait('two group receipts',()=>evaluate("document.querySelectorAll('.message-list article.assistant-answer').length===2"));
    const speakers=await evaluate("[...document.querySelectorAll('.assistant-answer .message-meta b')].map(e=>e.textContent.trim())");
    assert.deepEqual(speakers,['阿罗娜','普拉娜']);
    const results=(await readdir(folder)).filter(n=>n.endsWith('.docx'));assert.equal(results.length,1);
    const {unzipSync,strFromU8,zipSync,strToU8}=await import('fflate');
    const xml=strFromU8(unzipSync(await readFile(join(folder,results[0])))['word/document.xml']);
    assert.ok(xml.includes('阿罗娜、普拉娜')&&xml.includes('集合地点在西门'));
    const invoke=(query)=>evaluate('window.__TAURI_INTERNALS__.invoke("sync_workspace_files",'+JSON.stringify({pair,query:{room:'group-fixture',...query}})+')');
    assert.equal((await invoke({action:'folder-location'})).directory.toLowerCase().replaceAll('\\','/'),folder.toLowerCase().replaceAll('\\','/'));
    const shared=await invoke({action:'folder-location',room:'desktop-test'});
    assert.equal(shared.custom,false);assert.ok(shared.directory.endsWith('KivotosAssistantFiles'));
    const alternate=join(profile,'shared-alternate');await mkdir(alternate,{recursive:true});await writeFile(join(profile,'assistant-shared-folder.json'),JSON.stringify(alternate));
    assert.equal((await invoke({action:'folder-location',room:'desktop-test'})).directory,alternate);
    assert.equal((await invoke({action:'folder-location'})).directory,folder);
    await evaluate('window.__TAURI_INTERNALS__.invoke("sync_workspace_folder",{pair:"",room:"",global:true,choose:false})');
    assert.equal((await invoke({action:'folder-location',room:'desktop-test'})).directory,shared.directory);
    const legacy=join(profile,'assistant-workspace',pair,'desktop-test');await mkdir(legacy,{recursive:true});await writeFile(join(legacy,'旧稿.txt'),'原文');
    assert.equal((await invoke({action:'folder-restore-legacy',room:'desktop-test'})).count,1);
    assert.equal((await invoke({action:'folder-restore-legacy',room:'desktop-test'})).count,0);
    assert.equal(await readFile(join(shared.directory,'历史会话-desktop-test','旧稿.txt'),'utf8'),'原文');
    const note=await invoke({action:'folder-note',title:'资料来源',text:'图书馆位于西门'});
    if(process.env.KIVOTOS_TEST_PUBLIC_WEB==='1'){
      const article=await invoke({action:'folder-web-read',keyword:'https://example.com/'});
      const content=await readFile(join(folder,article.path),'utf8');assert.ok(content.includes('documentation')&&content.includes('来源：'));assert.match(content,/https:\/\/example\.com/);
      console.log('PASS: retrieved real public web source into the shared folder.');
    }
    const match=await invoke({action:'folder-search',keyword:'图书馆'});assert.ok(match.hits.some(hit=>hit.path===note.path&&hit.line===1));
    await writeFile(join(folder,'example.rs'),'// 第一行\n// 测试定位');
    assert.equal((await invoke({action:'folder-search',keyword:'测试定位'})).hits[0].line,2);
    const parts=unzipSync(await readFile(join(folder,results[0])));
    const split=xml.replace('阿罗娜、普拉娜','阿罗娜</w:t></w:r><w:r><w:t>、普拉娜');assert.notEqual(split,xml);
    parts['word/document.xml']=strToU8(split);await writeFile(join(folder,'跨段.docx'),zipSync(parts));
    const q={action:'folder-flow',path:'跨段.docx',steps:[{op:'snapshot'},{op:'office',edit:{op:'replace',find:'阿罗娜、普拉娜',value:'两位成员'}},{op:'export',format:'txt'}]};
    const template=await invoke({action:'folder-flow-save-template',title:'校对插件',steps:q.steps});
    assert.ok(template.path.endsWith('.flow.json'));
    assert.deepEqual((await invoke({action:'folder-flow-load-template',template:template.path})).steps,q.steps);
    const start=await invoke(q);
    const finished=await wait('Office workflow checkpoint',async()=>{const s=await invoke({action:'folder-flow-status',job:start.job});if(s.state==='failed')throw Error(s.detail);return s.state==='done'?s:false;});
    assert.equal(finished.done,3);assert.match(await readFile(join(folder,finished.path),'utf8'),/两位成员/);
    assert.ok((await invoke({action:'folder-flow-list'})).tasks.some(s=>s.job===start.job&&s.done===3));
    assert.equal((await invoke(q)).job,start.job);
    const table=await invoke({action:'folder-export',path:'跨段.docx',format:'xlsx'});
    const detailed=await invoke({action:'folder-document-tool',path:'跨段.docx',tool:'annotated'});
    assert.match(await readFile(join(folder,detailed.path),'utf8'),/集合地点在西门/);
    const pdf=await invoke({action:'folder-document-tool',path:'跨段.docx',tool:'pdf'});
    assert.equal((await readFile(join(folder,pdf.path))).subarray(0,5).toString(),'%PDF-');
    const revised=await invoke({action:'folder-document-tool',path:'跨段.docx',tool:'table',rows:2,cols:3});
    assert.match(strFromU8(unzipSync(await readFile(join(folder,revised.path)))['word/document.xml']),/<(?:\w+:)?tbl\b/);
    const added=await invoke({action:'folder-document-tool',path:table.path,tool:'sheet',value:'资料核对'});
    assert.match(strFromU8(unzipSync(await readFile(join(folder,added.path)))['xl/workbook.xml']),/资料核对/);
    console.log('PASS: shared workspace, legacy recovery, knowledge search and bundled native document tools.');
    const {fileURLToPath}=await import('node:url');
    const tool=fileURLToPath(new URL('../src-tauri/vendor/officecli-1.0.158/officecli.exe',import.meta.url));
    await promisify(execFile)(tool,['create',join(folder,'舞台.pptx')],{windowsHide:true,env:{...process.env,OFFICECLI_NO_AUTO_RESIDENT:'1',OFFICECLI_SKIP_UPDATE:'1'}});
    const slides=data=>Object.keys(unzipSync(data)).filter(k=>/^ppt\/slides\/slide\d+\.xml$/.test(k)).length;
    const slide=await invoke({action:'folder-document-tool',path:'舞台.pptx',tool:'slide'});
    assert.equal(slides(await readFile(join(folder,slide.path))),1+slides(await readFile(join(folder,'舞台.pptx'))));
    for(const toolName of ['stats','validate','forms','outline','issues']){
      const report=await invoke({action:'folder-document-tool',path:'跨段.docx',tool:toolName});
      assert.ok((await readFile(join(folder,report.path),'utf8')).trim().length>8);
    }
    console.log('PASS: Word tables, Excel sheets, PowerPoint slides, PDF and document inspection reports.');
    const init=await invoke({action:'folder-office',path:table.path,edit:{op:'cell',cell:'A2',value:'10'}});
    const calc=await invoke({action:'folder-office',path:init.path,edit:{op:'formula',cell:'B2',value:'=A2*3',recalc:true}});
    const sheet=strFromU8(unzipSync(await readFile(join(folder,calc.path)))['xl/worksheets/sheet1.xml']);
    assert.match(sheet,/<(?:[a-z]+:)?f[^>]*>A2\*3<\//);assert.match(sheet,/<(?:[a-z]+:)?v[^>]*>30<\//);
    console.log('PASS: spreadsheet revision has an Excel formula and its recalculated value.');
    const http=await import('node:http');
    let release,seen=false;
    const gate=new Promise(ok=>{release=ok;});
    const service=http.createServer(async(req,res)=>{
      let body='';for await(const chunk of req)body+=chunk;
      seen=body.includes('检查两位成员姓名顺序');
      await gate;res.writeHead(200,{'content-type':'application/json'});res.end(JSON.stringify({choices:[{message:{content:'核对通过：阿罗娜、普拉娜'}}]}));
    });
    await new Promise((ok,fail)=>service.on('error',fail).listen(Number(process.env.KIVOTOS_FIXTURE_MODEL_PORT),'127.0.0.1',ok));
    try{
      await writeFile(join(folder,'SKILL.md'),'检查两位成员姓名顺序');
      const skill=await invoke({action:'folder-flow',path:'跨段.docx',steps:[{op:'skill',skillPath:'SKILL.md'},{op:'export',format:'docx'}]});
      await wait('skill reached the selected model',()=>seen);await invoke({action:'folder-flow-pause',job:skill.job});release();
      const state=()=>invoke({action:'folder-flow-status',job:skill.job});
      await wait('checkpoint after the in-flight step',async()=>{const s=await state();return s.state==='paused'&&s.done===1;});
      assert.equal((await invoke({action:'folder-flow-plan',job:skill.job})).steps[0].skillPath,'SKILL.md');
      await invoke({action:'folder-flow-resume',job:skill.job});
      const done=await wait('resume only remaining export',async()=>{const s=await state();return s.state==='done'?s:false;});
      const verified=strFromU8(unzipSync(await readFile(join(folder,done.path)))['word/document.xml']);
      assert.ok(verified.includes('核对通过'));console.log('PASS: selected Markdown skill, durable pause and resume, reusable plan and physical Word result.');
    }finally{release();service.close();}
    console.log('PASS: composer generated one physical DOCX from two files in the selected folder, Arona and Plana replied separately, verified split-run Office editing + snapshot + export and idempotent checkpoint replay.');
    process.exit(0);
  }
  if (phase === 'android-peer') {
    await click('文件助手');
    const roomFlag="Array.from(document.querySelectorAll('label')).find(x=>x.textContent.includes('启用本会话的文件助手'))?.querySelector('input')";
    await wait('activate room assistant',()=>evaluate("(()=>{const e="+roomFlag+";if(!e)return false;if(!e.checked)e.click();return e.checked;})()"));
    await click('设备与数据');await click('连接设置');
    await wait('enable paired file reader',()=>evaluate(`(() => {
      const field=[...document.querySelectorAll('label')].find(l=>l.textContent.includes('开启 Wi-Fi 文件助手'))?.querySelector('input');
      if(!field)return false;if(!field.checked)field.click();return field.checked;
    })()`));
    await click('显示配对二维码');
    const png = await wait('locally rendered pairing QR', () => evaluate('document.querySelector(".pairing-qr img")?.src'));
    assert.ok(png.startsWith('data:image/png;base64,'));
    await click('手动配对与恢复');
    const pair=hash('kivotos-pair-v1:'+await wait('fixture pairing code',code));
    const sharedId='e0344ef5-26e8-4c85-af9a-f735f1914ad9';
    const content=Array.from({length:65},(_,i)=>'线索 '+(i+1)).join('\n');
    await mkdir(join(profile,'device-files'),{recursive:true});
    await writeFile(join(profile,'device-files',sharedId+'.blob'),content);
    const secondId='1489ddac-8189-4175-b034-e5f3badd32cf';
    const secondText='会议纪要\n集合地点在西门。';
    await writeFile(join(profile,'device-files',secondId+'.blob'),secondText);
    const draftId='81aefac7-7c80-4026-9a4a-3156cf5841dd';
    const draftContent='测试正文\n第二行\n第二行';
    await writeFile(join(profile,'device-files',draftId+'.blob'),draftContent);
    const fileCard=(id,name,text)=>({id,owner:'desktop',room:'desktop-test',mode:'dialogue',name,size:Buffer.byteLength(text),digest:hash(text),ready:true,published:true});
    const readOnlyId='20751421-1fe8-4fc3-880c-7bf08b704fc0';
    await writeFile(join(profile,'device-files',readOnlyId+'.blob'),draftContent);
    await writeFile(join(profile,'device-sync','sync_files_'+pair),JSON.stringify([{...fileCard(readOnlyId,'只读资料.txt',draftContent),room:'shared-offline',draft:true,published:false},{...fileCard(sharedId,'线索.txt',content),created:1700000000000,hasCaption:true,instruction:'看看这些线索'},fileCard(secondId,'纪要.md',secondText),{...fileCard(draftId,'草稿验收.txt',draftContent),mode:'dialogue',room:'phone-test',draft:true,published:false}]));
    await click('文件与数据');
    await wait('open named fixture file',()=>evaluate(`(() => {const card=[...document.querySelectorAll('.sync-file-card')].find(c=>c.querySelector('strong')?.textContent==='线索.txt'); const read=card&&[...card.querySelectorAll('button')].find(b=>b.textContent.trim()==='用文件助手阅读'); if(!read)return false;read.click();return true;})()`));
    await wait('line numbers shown in original file',()=>evaluate('document.querySelector(".reader pre")?.textContent.includes("1  线索 1")'));
    await click('加入摘录夹');
    await evaluate(`(() => {const field=document.querySelector('.reader select');field.value='${secondId}';field.dispatchEvent(new Event('change',{bubbles:true}));return true;})()`);
    await wait('second source rendered',()=>evaluate('document.querySelector(".reader pre")?.textContent.includes("2  集合地点在西门。")'));
    await click('加入摘录夹');
    await wait('two selected sources',()=>text('摘录夹 · 2 段'));
    assert.ok(await text('对照摘录'));
    await click('移除');await wait('source removed',()=>text('摘录夹 · 1 段'));
    await click('关闭');
    await click('同步概览');
    const adb = process.env.ADB_EXE, serial = process.env.SYNC_TEST_EMULATOR;
    assert.ok(adb && /^emulator-\d+$/.test(serial) && lanPort !== 18766);
    let service,ordinaryReads=0;
    if(process.env.KIVOTOS_FIXTURE_MODEL_PORT){
      const {createServer}=await import('node:http');
      const folder=join(profile,'KivotosAssistantFiles');
      await mkdir(folder,{recursive:true});await writeFile(join(folder,'fixture.wav'),Buffer.from('RIFF-fixture-silence'));
      service=createServer(async(req,res)=>{
        let input='';for await (const part of req)input+=part;
        if(req.url==='/v1/audio/transcriptions'){
          const accepted=input.includes('RIFF-fixture-silence')&&input.includes('whisper-1')&&input.includes('audio/wav');
          res.writeHead(accepted?200:400,{'content-type':'application/json'});res.end(JSON.stringify({text:'合成测试音频'}));return;
        }
        const parsed=JSON.parse(input);
        const reading=parsed.messages.some(m=>m.content.includes('只读资料.txt') && m.content.includes('第二行'));
        if(reading)ordinaryReads++;
        const accepted=req.url==='/v1/chat/completions' && parsed.model==='local-fixture' && (reading || parsed.messages.some(m=>m.content.includes('西门集合')));
        res.writeHead(accepted?200:400,{'content-type':'application/json'});
        res.end(JSON.stringify({choices:[{finish_reason:'stop',message:{content:reading?'我读到了附件里的第二行。':JSON.stringify({summary:'在西门集合'})}}]}));
      });
      await new Promise((ok,fail)=>service.on('error',fail).listen(Number(process.env.KIVOTOS_FIXTURE_MODEL_PORT),'127.0.0.1',ok));
    }
    const child = await promisify(execFile)(adb,['-s',serial,'shell','am','instrument','-w','-r',
      '-e','class','com.mrfeng.kivotoschat.ComputerPairingTest',
      '-e','fixtureAnswer',service?'true':'false','-e','measure',process.env.SYNC_BENCH==='1'?'true':'false','-e','fixtureQr',png.split(',')[1],'-e','fixturePort',String(lanPort),
      'com.mrfeng.kivotoschat.test/androidx.test.runner.AndroidJUnitRunner'],{timeout:process.env.SYNC_BENCH==='1'?470000:260000,windowsHide:true}).catch(e=>{throw Error('Android peer failed: '+String(e.stderr).slice(-600))});

    if(!/OK \(1 test\)/.test(child.stdout))throw Error('Android 验收失败 '+child.stdout.split('\n').filter(s=>/Assertion|expected|Exception|Error|ComputerPairingTest.kt/.test(s)).slice(0,10).join('\n'));
    if(process.env.SYNC_BENCH==='1'){
      const result=child.stdout.match(/measurement=(bytes=\d+ millis=\d+)/);
      assert.ok(result);console.log(result[1]);process.exit(0);
    }
    await wait('pre-upgrade phone delivery saved as an actual workspace file',async()=>{
      const directory=join(profile,'KivotosAssistantFiles');
      const file=(await readdir(directory)).find(n=>n.endsWith('-历史交付.txt'));
      return file && await readFile(join(directory,file),'utf8')==='升级前已保存的结果';
    });
    await wait('verified scope mirror committed',async()=>{
      const saved=JSON.parse(await readFile(join(profile,'workspace-v1.json'),'utf8'));
      const room=saved.conversations.find(r=>r.id==='phone-test');
      return room?.messages.some(m=>m.id==='scoped-new')&&!room.messages.some(m=>m.id==='phone-1');
    });
    const stored=JSON.parse(await readFile(join(profile,'workspace-v1.json'),'utf8'));
    const phone=stored.conversations.find(r=>r.id==='phone-test');
    const offlineRoom=stored.conversations.find(r=>r.id==='shared-offline');
    assert.deepEqual(offlineRoom.messages.map(m=>m.id).sort(),['offline-desktop','offline-phone']);
    assert.equal(offlineRoom.bio,'保留手机简介');
    assert.equal(phone.bio,'手机填写的简介');
    assert.equal(stored.defaultFileBackend,'hermes');
    assert.equal(offlineRoom.fileBackend,'openclaw');
    assert.equal(stored.conversations.find(r=>r.id==='desktop-test').fileBackend,'wifi');
    assert.match(phone.avatar,/^data:image\/jpeg;base64,/);
    assert.match(stored.profile.avatar,/^data:image\/jpeg;base64,/);
    assert.ok(stored.stickers.some(id=>stored.stickerNames[id]==='自己的蓝色表情'));
    assert.equal(phone.messages.filter(m=>m.id.startsWith('phone-')).length,409);
    assert.ok(phone.messages.some(m=>m.id==='scoped-new'&&m.syncedHistory));
    assert.ok(!phone.messages.some(m=>m.id==='phone-1'||m.id==='private-story'));
    assert.ok(!stored.conversations.some(r=>r.id==='excluded-role'));
    assert.deepEqual(stored.conversations.find(r=>r.id==='desktop-test').messages.filter(m=>m.id.startsWith('live-')).map(m=>m.text),['你好','第一句','第二句']);
    assert.ok(stored.conversations.some(r=>r.id==='desktop-test'&&r.messages.some(m=>m.id==='desktop-message')));
    await click('返回消息');
    await click('打开安卓验收的聊天');
    await wait('composer',()=>evaluate('!!document.querySelector(".composer textarea")'));
    await evaluate("(()=>{const t=document.querySelector('.composer textarea');t.value='前后';t.dispatchEvent(new Event('input',{bubbles:true}));t.focus();t.setSelectionRange(1,1);return true})()");
    await click('表情');await click('插入 😀');
    await wait('emoji inserted at caret',()=>evaluate('document.querySelector(".composer textarea").value==="前😀后"'));
    await click('表情');await click('我的表情');
    const crosses=()=>evaluate('document.querySelectorAll(".sticker-tray .remove-sticker").length');
    assert.equal(await crosses(),0);await click('管理');assert.ok(await crosses()>0);await click('完成');assert.equal(await crosses(),0);
    await click('使用表情');
    await wait('received sticker in composer',()=>evaluate('!!document.querySelector(".draft-writing .sticker-chip img")'));
    await wait('sticker inserted at caret',()=>evaluate("document.querySelector('.sticker-chip').previousSibling?.textContent==='前😀' && document.querySelector('.sticker-chip').nextSibling?.textContent==='后'"));
    await evaluate("document.execCommand('insertText',false,'继续说')");
    await wait('text follows sticker in the same draft',()=>evaluate("document.querySelector('.mixed-draft').innerText.includes('继续说')"));
    await evaluate("(()=>{const f=document.querySelector('.mixed-draft'),chip=f.querySelector('.sticker-chip'),r=document.createRange();f.focus();r.setStartAfter(chip);r.collapse(true);const s=getSelection();s.removeAllRanges();s.addRange(r);return true})()");
    await pressKey('Backspace',8);await wait('removing only the sticker preserves text',()=>evaluate("document.querySelector('.composer textarea').value==='前😀继续说后'"));
    await wait('pending file restored in correct chat',()=>evaluate("document.querySelector('.pending-attachment strong')?.textContent==='草稿验收.txt'"));
    await evaluate("(()=>{const t=document.querySelector('.composer textarea');t.value='统计字数';t.dispatchEvent(new Event('input',{bubbles:true}));t.focus();return true})()");
    await pressKey('Enter',13);
    await wait('one file card in timeline including request and measured answer',()=>evaluate("document.querySelectorAll('.message-list .sync-file-card').length===1 && document.querySelector('.message-list .assistant-answer')?.innerText.includes('3 行') && [...document.querySelectorAll('.message-list .bubble')].some(b=>b.textContent.trim()==='统计字数' && (document.querySelector('.message-list .sync-file-card').compareDocumentPosition(b)&Node.DOCUMENT_POSITION_FOLLOWING)!==0) && !document.querySelector('.message-list .sync-file-card .instruction')"));
    assert.ok(await evaluate("document.querySelector('.message-list .assistant-answer .message-meta b').innerText==='安卓验收'"));
    await evaluate("(()=>{const t=document.querySelector('.composer textarea');t.value='把这个做成word';t.dispatchEvent(new Event('input',{bubbles:true}));t.focus();return true;})()");
    await pressKey('Enter',13);
    await wait('a real Word delivery is shown in this room',()=>evaluate("[...document.querySelectorAll('.message-list .sync-file-card strong')].some(e=>e.textContent==='草稿验收.docx')"));
    const index=JSON.parse(await readFile(join(profile,'assistant-workspace',pair,'deliveries.json'),'utf8'));
    const made=index.filter(a=>a.room==='phone-test');assert.equal(made.length,1);assert.equal(made[0].actorName,'安卓验收');
    const office=await readFile(join(profile,'device-files',made[0].id+'.blob'));
    assert.equal(office.subarray(0,2).toString(),'PK');assert.equal(hash(office),made[0].digest);
    await click('同步原件');
    await wait('transfer notice belongs to file',()=>evaluate("document.querySelector('.message-list .sync-file-card')?.innerText.includes('已请求向另一端传送原件')"));
    await click('打开电脑验收的聊天');
    assert.equal(await text('已请求向另一端传送原件'),false);
    await click('打开安卓验收的聊天');await click('从本机移除卡片');await wait('only one card remains',()=>evaluate("document.querySelectorAll('.message-list .sync-file-card').length===1"));await click('从本机移除卡片');
    await wait('card removed and no leftover toolbar notice',()=>evaluate("!document.querySelector('.message-list .sync-file-card') && !document.body.innerText.includes('已请求向另一端传送原件')"));
    await click('打开同一联系人的聊天');
    await wait('phone attachment copy card precedes its synced message',()=>evaluate("(()=>{const c=[...document.querySelectorAll('.message-list .sync-file-card')].find(c=>c.innerText.includes('手机附件节选.txt'));const m=[...document.querySelectorAll('.message-list .bubble')].find(b=>b.innerText==='手机离线发送');return !!(c&&m&&(c.compareDocumentPosition(m)&Node.DOCUMENT_POSITION_FOLLOWING));})()"));
    await wait('attachment in the ordinary room',()=>evaluate("document.querySelector('.pending-attachment strong')?.textContent==='只读资料.txt'"));
    await evaluate("(()=>{const t=document.querySelector('.composer textarea');t.value='统计字数';t.dispatchEvent(new Event('input',{bubbles:true}));t.focus();return true})()");
    await pressKey('Enter',13);
    if(service){
      await wait('opted-out room read the actual attachment and replied as character',()=>text('我读到了附件里的第二行。'));
      assert.equal(ordinaryReads,1);
    }
    await click('阅读正文');
    await wait('read-only content',()=>evaluate("document.querySelector('.reader pre')?.innerText.includes('第二行')"));
    assert.equal(await evaluate("document.querySelector('.reader').innerText.includes('向模型询问')"),false);
    await click('关闭');
    assert.equal(await evaluate("!!document.querySelector('.message-list .assistant-answer')"),false);
    assert.equal(await evaluate("document.querySelector('.message-list .sync-file-card').innerText.includes('处理文件要求')"),false);
    await click('打开安卓验收的聊天');
    await click('连接手机');await click('文件助手');
    assert.ok(await text('Wi-Fi 文件助手设置'));
    const taskToggle = "Array.from(document.querySelectorAll('label')).find(x=>x.textContent.includes('启用本会话的文件助手')).querySelector('input')";
    assert.equal(await evaluate(taskToggle+'.checked'),true);
    await evaluate(taskToggle+'.click()');
    assert.equal(await evaluate(taskToggle+'.checked'),false);
    const side=b=>evaluate("window.dispatchEvent(new MouseEvent('mouseup',{button:"+b+",bubbles:true,cancelable:true}))");
    await side(3);await wait('mouse back to device settings',()=>text('设备同步'));
    await side(4);await wait('mouse forward to assistant',()=>text('Wi-Fi 文件助手设置'));
    assert.equal(await evaluate(taskToggle+'.checked'),false);
    await click('角色记忆');await click('查看角色记忆与上下文');await click('选择角色');
    await wait('role picker with avatars',()=>evaluate('document.querySelectorAll(".actor-picker .choices .avatar").length>=2'));
    await evaluate("document.querySelector('.actor-picker .choices button').click()");
    await wait('selected actor context',()=>text('召回明细'));
    service?.close();
    console.log('PASS: Android and Windows native Word delivery, authenticated workspace reading, checkpointed file analysis and audio transcription fixture, one ordinary chat reply to the attachment body, separate caption below card, opted-out attachment read-only, separate assistant author, missing card inventory repair, paired model route, QR, 410 multi-page messages with reopened Android ledger, mixed-writer replay, two-file excerpt selection and removal, scoped Wi-Fi file reading, silent history, one-way scope, mirror cleanup, excluded story/role and destination-only role retained.');
    process.exit(0);
  }
  await click('保存档位');
  await click('手动配对与恢复');
  const secret = await wait('pair code', code);
  assert.equal(secret.length, 64);
  assert.ok(await evaluate('document.querySelector("input[aria-label=配对码]").getBoundingClientRect().width') > 300);
  assert.ok(await wait('saved tier layout',()=>evaluate(`(() => {
    const tier = document.querySelector('.sync-tiers').getBoundingClientRect();
    const save = [...document.querySelectorAll('button')].find(b => b.textContent.trim() === '保存档位')?.getBoundingClientRect();
    return save && save.top > tier.bottom + 8;
  })()`)));
  const pair = hash('kivotos-pair-v1:' + secret);
  const key = Buffer.from(hash('kivotos-data-v1:' + secret), 'hex');
  const lan = Buffer.from(hash('kivotos-lan-v1:' + secret), 'hex');
  await click('连接诊断与蓝牙地址');
  await wait('signed loopback without phone contact',()=>text('本机回环 · 已收到签名回执'));
  assert.ok(await text('最近通过验证 · 尚未收到'));
  assert.equal(await discover(lan), true);
  await click('同步概览'); await click('立即同步');
  await click('按此范围同步');
  await click('连接设置');
  await click('检查配对设备发现');
  assert.equal(await discover(randomBytes(32)), false);
  assert.equal(await discover(lan), true);
  function seal(content, isFile = false) {
    const id = hash(JSON.stringify(content));
    const iv = randomBytes(12);
    const enc = createCipheriv('aes-256-gcm', key, iv);
    enc.setAAD(Buffer.from('android:' + id));
    const encrypted = Buffer.concat([iv, enc.update(JSON.stringify(content)), enc.final(), enc.getAuthTag()]);
    return { id, data: encrypted.toString('base64'), file: isFile };
  }
  function open(row) {
    const data = Buffer.from(row.data, 'base64');
    const dec = createDecipheriv('aes-256-gcm', key, data.subarray(0, 12));
    dec.setAAD(Buffer.from('desktop:' + row.id));
    dec.setAuthTag(data.subarray(-16));
    return JSON.parse(Buffer.concat([dec.update(data.subarray(12, -16)), dec.final()]));
  }
  const sign = (prefix, bytes) => createHmac('sha256', lan).update(prefix).update(bytes).digest('hex');
  const exchange = (put = [], ack = [], check = [], requestPair = pair, probe = false) => new Promise((resolve, reject) => {
    const stamp = Math.floor(Date.now() / 1000);
    const body = Buffer.from(JSON.stringify({ pair: requestPair, side: 'android', put, ack, check, probe, nonce: randomUUID() }));
    const signature = sign('request:' + stamp + ':', body);
    const socket = createConnection({ host: '127.0.0.1', port: lanPort }, () =>
      socket.write(Buffer.concat([Buffer.from(`${body.length} ${stamp} ${signature}\n`), body])));
    const buffers = [];
    socket.setTimeout(3500, () => socket.destroy(new Error('LAN response timed out')));
    socket.on('data', data => buffers.push(data));
    socket.on('error', reject);
    socket.on('end', () => {
      try {
        const raw = Buffer.concat(buffers);
        const newline = raw.indexOf(10);
        const [limit, proof] = raw.subarray(0, newline).toString().split(' ');
        const bytes = raw.subarray(newline + 1);
        assert.equal(Number(limit), bytes.length);
        assert.equal(proof, sign('response:' + signature + ':', bytes));
        resolve(JSON.parse(bytes));
      } catch (error) { reject(error); }
    });
  });
  const sendPacket = (row, label) => wait(label, async () => {
    const response = await exchange([row]);
    return response.accepted.includes(row.id);
  });
  const owner = randomUUID(), fileId = randomUUID();
  await click('同步概览');
  await wait('listening instructions', () => text('电脑已准备好'));
  await assert.rejects(exchange([], [], [], hash('different-test-pair')));
  await wait('pairing mismatch shown on computer', () => text('配对码未通过'));
  const probe=await exchange([], [], [], pair, true);
  assert.equal(probe.probe,true);
  assert.equal(probe.desktopVersion,JSON.parse(await readFile(new URL('../package.json',import.meta.url),'utf8')).version);
  await click('连接设置'); await click('连接诊断与蓝牙地址');
  await wait('updated diagnostic report', async () => await text('同步端口已监听') && !await text('最近通过验证 · 尚未收到'));
  assert.equal(await text('最近通过验证 · 尚未收到'), false);
  assert.ok(await text('已保存配对校验号 · '+pair.slice(0,4).toUpperCase()+'-'+pair.slice(4,8).toUpperCase()));
  assert.ok(await text('已通过连接验证，尚未收到手机的数据交换请求'));
  assert.equal(await text('手机已通过本地网络连接'), false);
  const at = Date.now();
  const record = (key, value) => ({ key, at, side: 'android', value });
  const messages = seal([
    record('world/base', { id: 'base', name: '本', affinityEnabled: true }),
    record('room/' + owner, { id: owner, world: 'base', name: '手机同步验收', persona: '验收角色', createdAt: at,
      signature: '同步后的签名', palette: 'violet', affinityScore: 76 }),
    record('message/' + owner + '/phone-message', { id: 'phone-message', text: '来自手机侧的验收消息', mode: 'dialogue', mine: false, time: at, status:'proactive' }),
    { ...record('memory/' + owner + '/memo', { id:'memo', topic:'约定', text:'周末看书', createdAt:at, updatedAt:at, enabled:true, pinned:true }), side:'desktop' },
  ]);
  const data = randomBytes(590000);
  const card = seal({ type: 'card', card: { id: fileId, owner: 'android', name: '实际续传测试.bin',
    size: data.length, digest: hash(data), auto: false, room: owner, mode: 'dialogue' } }, true);
  await wait('listener', () => exchange([messages, card]));
  const file = async () => JSON.parse(await readFile(join(profile, 'workspace-v1.json'), 'utf8'));
  const received = await wait('phone message', async () => (await file()).conversations.find(r => r.id === owner));
  await click('同步概览');
  await wait('verified Wi-Fi connection shown', () => text('手机已通过本地网络连接'));
  await click('连接设置'); await click('连接诊断与蓝牙地址');
  await wait('separate verified exchange timestamp',()=>text('最近手机数据交换 · '));
  assert.equal(received.messages[0].text, '来自手机侧的验收消息');
  assert.equal(received.messages[0].proactive, true);
  assert.equal(received.signature, '同步后的签名');
  assert.equal(received.palette, 'violet');
  assert.equal(received.affinityScore, 76);
  assert.equal(received.notes, '周末看书');
  assert.equal(received.syncMemories[0].pinned, true);
  assert.equal((await file()).worlds.find(w => w.id === 'base').affinityEnabled, true);
  await click('文件与数据');
  await wait('file card', () => text('实际续传测试.bin'));
  assert.equal(await stat(join(profile, 'device-files', fileId + '.blob')).then(() => true, () => false), false);
  await mkdir(join(profile, 'device-files'), { recursive: true });
  await writeFile(join(profile, 'device-files', fileId + '.part'), Buffer.alloc(113, 1));
  await click('下载原件');
  async function wanted(offset) {
    const state = await exchange();
    const row = state.received.find(row => row.file && open(row).type === 'want' && open(row).offset === offset);
    if (!row) return;
    await exchange([], [row.id]);
    return open(row);
  }
  const first = await wait('request for first block', () => wanted(0));
  function block(offset, request) {
    return seal({ type: 'block', id: fileId, offset, request,
      bytes: data.subarray(offset, offset + 512 * 1024).toString('base64') }, true);
  }
  const chunk = block(0, first.request);
  await sendPacket(chunk, 'accept first original block');
  await wait('first block durable', async () => (await stat(join(profile, 'device-files', fileId + '.part'))).size === 512 * 1024);
  await sendPacket(chunk, 'duplicate original block is accepted idempotently');
  const next = await wait('request for next block', () => wanted(512 * 1024));
  assert.equal(next.request, first.request);
  await click('暂停下载');
  await wait('download paused', () => text('下载已暂停'));
  const lateBlock = block(512 * 1024, next.request);
  await sendPacket(lateBlock, 'old block arriving after pause');
  await wait('late block acknowledged but discarded', async () => (await exchange([], [], [lateBlock.id])).done.includes(lateBlock.id));
  assert.equal((await stat(join(profile, 'device-files', fileId + '.part'))).size, 512 * 1024);
  assert.equal(await stat(join(profile, 'device-files', fileId + '.blob')).then(() => true, () => false), false);
  await click('已暂停');
  assert.equal(await text('实际续传测试.bin'), true);
  await click('全部');
  await click('继续下载');
  const resumed = await wait('resumed request uses new identity', async () => {
    const request = await wanted(512 * 1024);
    return request?.request !== next.request ? request : undefined;
  });
  assert.notEqual(resumed.request, first.request);
  await sendPacket(block(512 * 1024, resumed.request), 'resume original block');
  const copied = await wait('verified file', () => readFile(join(profile, 'device-files', fileId + '.blob')));
  assert.equal(hash(copied), hash(data));
  await click('同步概览'); await click('暂停同步');
  await wait('global pause closes listener', async () => !(await exchange().then(() => true, () => false)));
  await click('连接设置'); assert.equal(await code(), secret); await click('同步概览');
  await click('继续同步');
  await wait('resumed listener accepts same pairing', () => exchange());
  await click('同步记录');
  await wait('journal shows actual connection', () => text('本地网络已连接'));
  assert.equal(await evaluate('document.querySelector(".sync-journal").innerText.includes(' + JSON.stringify(secret) + ')'), false);
  const screenshotId = nonce++;
  const screenshot = new Promise(resolve => callbacks.set(screenshotId, resolve));
  await evaluate('document.querySelector(".sync-settings").scrollIntoView({block:"start"}); true');
  ws.send(JSON.stringify({id:screenshotId,method:'Page.captureScreenshot',params:{format:'png'}}));
  const screenshotResult = await screenshot;
  await writeFile(join(profile, 'sync-center.png'), Buffer.from(screenshotResult.result.data,'base64'));
  await sendPacket(messages, 'duplicate text is accepted idempotently');
  assert.equal((await file()).conversations.find(r => r.id === owner).messages.length, 1);
  if (phase === 'pair') {
    await click('暂停同步');
    await wait('paused before restart',()=>evaluate('[...document.querySelectorAll("button")].some(b=>!b.disabled&&b.innerText.trim()==="继续同步")'));
    assert.equal(await discover(lan),false);
    await writeFile(join(profile, 'pair-proof.txt'), hash(secret));
    await writeFile(join(profile, '..', 'external-export.txt'), 'backup kept');
    console.log(JSON.stringify({ ready: true, fullPairWidth: true, text: true, resumedOffset: resumed.offset, digestVerified: true,
      delayedBlockDropped: true, pausedDownloadResumed: true, globalPauseClosedListener: true, resumedWithSamePair: true, journalRedacted: true }));
    process.exit(0);
  }
  await click('连接设置'); await click('Base');
  await click('保存档位');
  await wait('listener is stopped', async () => !(await exchange().then(() => true, () => false)));
  assert.equal(await text('电脑局域网地址'), false);
  console.log(JSON.stringify({ ready: true, text: true, originalWasManual: true, resumedOffset: next.offset, digestVerified: true, downgradeClosedLan: true }));
} catch (error) {
  console.error('Sync check failed during '+phase);
  throw error;
} finally {
  ws.close();
}
