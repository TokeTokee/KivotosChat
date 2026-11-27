import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { readFile, readdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { setTimeout as pause } from 'node:timers/promises';

const debugPort = Number(process.argv[2]);
const profile = process.argv[3];
const screenshot = process.argv[4];
assert.ok(debugPort && profile, 'Pass a local WebView debug port and a temporary app data directory');
const logged = [];
const mock = createServer(async (request, response) => {
  const chunks = [];
  for await (const chunk of request) chunks.push(chunk);
  const { url, method, headers } = request;
  const body = chunks.length ? JSON.parse(Buffer.concat(chunks)) : null;
  logged.push({ url, method, auth: headers.authorization, body });
  response.setHeader('Content-Type', 'application/json');
  if (headers.authorization !== 'Bearer smoke-local-token') {
    response.writeHead(401).end('{}');
    return;
  }
  if (method === 'GET' && url === '/v1/models') {
    response.end(JSON.stringify({ data: [{ id: 'smoke-model' }] }));
  } else if (method === 'POST' && url === '/v1/chat/completions') {
    const system = body.messages[0].content;
    const source = body.messages.at(-1)?.content;
    let review;
    if(system.includes('审核角色会话')){
      const req=JSON.parse(source);
      const evidence=req.messages.find(m=>m.text==='约在咖啡厅门口');
      review=JSON.stringify({items:req.lane==='dialogue' && evidence?[{kind:'memory',subject:req.actors[0].id,
        target:'local-user',topic:'约见',value:'约在咖啡厅门口',source:evidence.id,quote:evidence.text}]:[]});
    }
    const reply = review ?? (system.includes('这是群聊')?(source.includes('请让成员')?'助理：我来接下一轮。':'回归向导：@老师 请看这条群消息。'):
      source==='模拟多段'?'已经出发。\n这条应被中断。\n这条也应被中断。':
      system.includes('可编辑的中文剧情过渡') ? '大家合上书，把借阅手续办妥，沿临街的连廊走了十分钟，和向导一起抵达车站。' :
      source.includes('推进当前剧情') ? '剧情推进完成' :
      system.includes('地点：车站') ? '站台上的提示灯亮了。' :
      system.includes('地点：图书馆') ? '阅览室的灯已经打开。' :
      system.includes('此模式用于线下剧情') ? '咖啡厅见面了。' : '收到来自模型的手机消息。');
    response.end(JSON.stringify({ choices: [{ message: { content: reply } }] }));
  } else response.writeHead(404).end('{}');
});
await new Promise(resolve => mock.listen(0, '127.0.0.1', resolve));
const base = `http://127.0.0.1:${mock.address().port}/v1`;
try {
  const targetDeadline = Date.now() + 20_000;
  let page;
  while (!page && Date.now() < targetDeadline) {
    try {
      const response = await fetch(`http://127.0.0.1:${debugPort}/json/list`, { signal: AbortSignal.timeout(1_000) });
      page = (await response.json()).find(entry => entry.type === 'page' && entry.title === 'KivotosChat');
    } catch {}
    if (!page) await pause(300);
  }
  assert.ok(page, 'KivotosChat WebView did not open');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  let serial = 0;
  const pending = new Map();
  ws.addEventListener('message', ({ data }) => {
    const packet = JSON.parse(data);
    const callback = pending.get(packet.id);
    if (callback) {
      pending.delete(packet.id);
      callback(packet);
    }
  });
  await new Promise((resolve, reject) => {
    ws.addEventListener('open', resolve, { once: true });
    ws.addEventListener('error', reject, { once: true });
  });
  function rpc(method, params = {}) {
    return Promise.race([
      new Promise(resolve => {
        const id = ++serial;
        pending.set(id, resolve);
        ws.send(JSON.stringify({ id, method, params }));
      }),
      pause(90_000, null, { ref: false }).then(() => { throw new Error(`${method} timed out`); }),
    ]);
  }
  try {
    const body = async ({ base }) => {
      const until = async (check, label) => {
        for (let trial = 0; trial < 100; trial++) {
          if (check()) return;
          await new Promise(resolve => setTimeout(resolve, 50));
        }
        throw new Error('Not found: ' + label + ' / ' + document.body.innerText.slice(0, 1200));
      };
      const show = text => document.body.innerText.includes(text);
      const click = async (text, parent = document) => {
        const button = () => [...parent.querySelectorAll('button')].find(node => !node.disabled &&
          (node.textContent.trim() === text || node.getAttribute('aria-label') === text || node.textContent.trim().startsWith(text + ' ')));
        await until(button, text);
        button().click();
        await new Promise(resolve => setTimeout(resolve, 80));
      };
      const field = (name, value, parent = document.querySelector('dialog')) => {
        const label = [...parent.querySelectorAll('label')].find(node => [...node.childNodes]
          .filter(child => child.nodeType === Node.TEXT_NODE).map(child => child.textContent).join('').trim() === name);
        const control = label?.querySelector('input, textarea, select') ?? parent.querySelector(name);
        if (!control) throw new Error('Field not found: ' + name);
        control.value = value;
        control.dispatchEvent(new Event('input', { bubbles: true }));
        control.dispatchEvent(new Event('change', { bubbles: true }));
      };
      const opened = () => document.querySelector('dialog[open]');
      await until(() => show('We can fix that'), 'welcome screen');
      await click('新建角色'); await until(opened, 'role editor');
      field('名称', '回归向导'); field('简介', '本机测试'); field('角色设定', '亲切的测试向导'); field('开场白', '我在这里。');
      field('个性签名', '雨后见'); field('资料配色', 'violet');
      await click('保存', opened()); await until(() => show('我在这里。'), 'open created role');
      await click('设置'); await click('添加配置'); await until(opened, 'API editor');
      field('配置名称', '本机模拟'); field('接口地址', base); field('API 密钥', 'smoke-local-token');
      await click('读取模型列表', opened()); await until(() => show('已读取 1 个模型'), 'fetched models');
      field('模型', 'smoke-model'); await click('保存配置', opened()); await until(() => show('本机模拟'), 'saved model');
      await click('消息');
      const random=Math.random;
      try{
        Math.random=()=>0.88;
        field('.composer textarea','模拟多段',document);await click('发送');
        await until(()=>show('已经出发。'),'first bubble');
        if(show('这条应被中断。'))throw new Error('Later bubble was exposed before its delay');
        field('.composer textarea','先别发了',document);await click('发送');
        await until(()=>show('收到来自模型的手机消息。'),'interrupted reply');
        await new Promise(resolve=>setTimeout(resolve,1650));
        if(show('这条应被中断。'))throw new Error('Interrupted bubble was delivered');
      }finally{Math.random=random;}
      field('.composer textarea', '约在咖啡厅门口', document); await click('发送');
      await until(() => show('收到来自模型的手机消息。'), 'returned mobile chat');
      await click('待确认 · 1');await until(opened,'review');await click('确认更新',opened());
      await click('剧情模式');
      if (document.querySelector('.message-list').innerText.includes('收到来自模型的手机消息。')) throw new Error('Dialogue appeared in story room');
      field('.composer textarea', '我们进入咖啡厅', document); await click('发送');
      await until(() => show('咖啡厅见面了。'), 'returned story');
      await click('推进剧情'); await until(() => show('剧情推进完成'), 'story advance');
      await click('消息记录'); field('[aria-label="搜索消息记录"]', '咖啡厅门口', document);
      await until(() => document.querySelectorAll('.history-hit').length === 1, 'cross-mode result');
      await click('收藏消息'); await click('收藏', document.querySelector('.history-controls'));
      document.querySelector('.history-hit').click();
      await until(() => document.querySelector('.message.located')?.innerText.includes('约在咖啡厅门口'), 'locate favorite in phone chat');
      await click('章节手记');await click('新建手记');await until(opened,'chapter form');
      field('章节标题','约见记录',opened());field('收录原话','约在咖啡厅门口',opened());
      await until(()=>opened()?.querySelector('.chapter-choice input'),'chapter message source');
      opened().querySelector('.chapter-choice input').click();await click('保存手记',opened());
      await until(()=>!opened(),'chapter saved');await until(()=>show('约见记录'),'saved chapter');
      await click('世界线'); await until(() => show('剧情时间线'), 'worlds');
      const affinity = [...document.querySelectorAll('label')].find(node => node.innerText.includes('量化好感'));
      affinity.querySelector('input').click();
      await click('联系人'); await until(() => show('雨后见'), 'contact signature');
      if (!document.querySelector('.profile-cover[data-palette="violet"]')) throw new Error('Contact palette not applied');
      await click('添加记忆'); field('主题', '行程'); field('记忆内容', '周末到车站集合'); await click('保存', opened());
      document.querySelector('.memory-entry summary').click();
      await click('停用', document.querySelector('.memory-entry')); await until(() => show('已停用'), 'memory disabled');
      const score = [...document.querySelectorAll('button')].find(node => node.innerText.includes('对我的好感'));
      score.click();
      await until(opened, 'affinity editor'); field('好感分', '78'); await click('保存', opened());
      await until(() => show('78 / 100'), 'saved affinity');
      await click('世界线');
      await click('新建世界线'); field('世界线名称', '回归分支'); await click('创建分支', opened());
      await until(() => show('当前 · 回归分支'), 'branched');
      await click('消息'); await click('打开回归向导的聊天');
      await click('剧情模式');
      await until(() => show('从现场开始'), 'empty branch story');
      await click('世界线');
      const strict = [...document.querySelectorAll('label')].find(node => node.innerText.includes('严格世界线'));
      if (!strict?.querySelector('input')) throw new Error('Strict worldline toggle missing');
      strict.querySelector('input').click();
      await click('消息'); await click('打开回归向导的聊天');
      field('.composer textarea', '我到了图书馆', document); await click('发送');
      await until(() => opened()?.innerText.includes('确认剧情场景'), 'strict arrival gate');
      if (opened().querySelector('input').value !== '图书馆') throw new Error('First scene did not propose the detected place');
      await click('确认并继续', opened()); await until(() => show('阅览室的灯已经打开。'), 'strict first scene');
      field('.composer textarea', '我到了车站', document); await click('发送');
      await until(() => opened()?.innerText.includes('本条写到了「车站」'), 'strict cross-place warning');
      if (document.querySelector('.composer textarea').value !== '我到了车站') throw new Error('Blocked draft was discarded');
      await click('生成过渡草稿', opened());
      await until(() => [...opened().querySelectorAll('textarea')].some(node => node.value.includes('沿临街的连廊')), 'model transition draft');
      await click('确认并继续', opened()); await until(() => show('站台上的提示灯亮了。'), 'resolved strict continuation');
      await click('文件'); await until(() => show('本机文件助手'), 'local file entry');
      await click('动态'); await click('发布动态');
      field('内容', '分支动态回归'); await click('发布', opened());
      await until(() => show('分支动态回归'), 'post published');
      await click('赞'); await until(() => show('已赞'), 'like');
      await click('评论'); field('.comment-form input', '动态评论回归', document); await click('发布');
      await until(() => show('动态评论回归'), 'comment');
      await click('发布动态');await until(opened,'image post form');
      const canvas=document.createElement('canvas');canvas.width=16;canvas.height=8;
      const context=canvas.getContext('2d');context.fillStyle='#3399ee';context.fillRect(0,0,16,8);
      const blob=await new Promise(resolve=>canvas.toBlob(resolve,'image/png'));
      const transfer=new DataTransfer();transfer.items.add(new File([blob],'动态测试.png',{type:'image/png'}));
      const file=opened().querySelector('input[type=file]');file.files=transfer.files;file.dispatchEvent(new Event('change',{bubbles:true}));
      await until(()=>opened()?.querySelector('.chat-photo')?.naturalWidth===16,'image stored');
      await click('发布',opened());await until(()=>!opened()&&document.querySelector('.post .chat-photo')?.naturalWidth===16,'picture only post');
      const pictureCard=()=>document.querySelector('.post .chat-photo')?.closest('.post');
      if(pictureCard().querySelector('.multiline'))throw Error('Pure image rendered a text placeholder');
      await click('收藏',pictureCard());await click('仅看收藏');await until(()=>document.querySelectorAll('.post').length===1,'only saved post');
      await click('赞',pictureCard());await click('评论',pictureCard());field('.comment-form input','图片还在',pictureCard());await click('发布',pictureCard());
      await click('编辑',pictureCard());await until(()=>opened()?.querySelector('.chat-photo')?.naturalWidth===16,'reopened saved picture');
      field('内容','补写图片说明',opened());await click('保存修改',opened());
      await until(()=>pictureCard()?.innerText.includes('补写图片说明')&&pictureCard().innerText.includes('已赞')&&pictureCard().innerText.includes('图片还在')&&pictureCard().innerText.includes('已收藏'),'edit retained reactions');
      await click('显示全部动态');await until(()=>document.querySelectorAll('.post').length===2,'all posts restored');
      await click('消息');await click('新建会话');await until(opened,'second actor');
      field('名称','助理',opened());await click('保存',opened());
      await click('新建会话');await until(opened,'group form');field('名称','测试交流群',opened());
      field('会话类型','group',opened());await until(()=>opened()?.querySelectorAll('.groups input').length===2,'members');
      for(const input of opened().querySelectorAll('.groups input')){input.click();await new Promise(resolve=>setTimeout(resolve,30));}
      await click('保存',opened());await until(()=>!opened(),'group saved');
      if(!show('发一条手机消息'))await click('手机对话');
      field('.composer textarea','@回归向导 请确认',document);await click('发送');
      await until(()=>show('@老师 请看这条群消息。'),'group mention');
      await click('提到我的消息');await until(opened,'mention inbox');
      const mention=opened().querySelector('button.detail-row');if(!mention)throw new Error('Missing unread mention');mention.click();
      await until(()=>document.querySelector('.message.located')?.innerText.includes('群消息'),'locate mention');
      await click('消息操作',document.querySelector('.message.located'));await click('带到成员私聊');await click('和助理私聊',opened());
      await until(()=>show('引用群消息 · 查看原文'),'private source draft');
      field('.composer textarea','我们私聊跟进',document);await click('发送');
      await click('查看群消息来源');await until(()=>document.querySelector('.message.located')?.innerText.includes('@老师'),'return to group source');
      const turnDetails=[...document.querySelectorAll('summary')].find(s=>s.innerText.includes('群聊接话'));
      turnDetails.click();await click('开始接话');await until(()=>show('我来接下一轮。'),'free round');
      await click('暂停接话');await new Promise(resolve=>setTimeout(resolve,1050));
      if([...document.querySelectorAll('.bubble')].filter(n=>n.innerText==='我来接下一轮。').length!==1)throw new Error('Paused group continued');
      await click('继续接话');await until(()=>[...document.querySelectorAll('.bubble')].filter(n=>n.innerText==='我来接下一轮。').length===2,'bounded second round');
      await until(()=>show('开始接话'),'free round budget consumed');
      await click('世界线');const firstScene=[...document.querySelectorAll('.scene-history summary')].find(s=>s.innerText.includes('图书馆'));
      if(!firstScene)throw new Error('Missing earlier scene event');firstScene.click();
      await click('从这个事件分支',firstScene.parentElement);field('世界线名称','旧场景分支',opened());await click('创建分支',opened());
      await until(()=>show('当前 · 旧场景分支'),'standalone event fork');
      return true;
    };
    const expression = `(${body})(${JSON.stringify({ base })})`;
    const result = await rpc('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true });
    assert.equal(result.result?.result?.value, true, JSON.stringify(result));
    if (screenshot) {
      const image = await rpc('Page.captureScreenshot', { format: 'png', fromSurface: true });
      await writeFile(screenshot, Buffer.from(image.result.data, 'base64'));
    }
    await rpc('Page.reload',{ignoreCache:true});
    const reopened=async()=>{
      const wait=async fn=>{for(let n=0;n<200;n++){if(fn())return;await new Promise(r=>setTimeout(r,35));}throw Error(document.body.innerText.slice(0,1500));};
      const btn=text=>[...document.querySelectorAll('button')].find(b=>b.innerText.trim()===text&&!b.disabled);
      await wait(()=>btn('世界线'));btn('世界线').click();
      const branch=()=>[...document.querySelectorAll('.world-tile')].find(b=>b.querySelector('strong')?.innerText==='回归分支');
      await wait(branch);branch().click();await wait(()=>btn('动态'));btn('动态').click();
      await wait(()=>btn('仅看收藏'));btn('仅看收藏').click();
      await wait(()=>document.querySelectorAll('.post').length===1&&document.querySelector('.post .chat-photo')?.naturalWidth===16);
      const post=document.querySelector('.post').innerText;
      return ['已赞','已收藏','补写图片说明','图片还在'].every(s=>post.includes(s));
    };
    const restored=await rpc('Runtime.evaluate',{expression:'('+reopened+')()',awaitPromise:true,returnByValue:true});
    assert.equal(restored.result?.result?.value,true,JSON.stringify(restored));
    if(process.env.KIVOTOS_QQ_TEST_SERVER_DIR){
      const {runQqSmoke}=await import('./qq-extras-smoke.mjs');
      await runQqSmoke(rpc,process.env.KIVOTOS_QQ_TEST_SERVER_DIR);
    }
  } finally { ws.close(); }
  await pause(450);
  const raw = await readFile(join(profile, 'workspace-v1.json'), 'utf8');
  assert.ok(!raw.includes('smoke-local-token'));
  const state = JSON.parse(raw);
  assert.equal(state.worlds.length, 3);
  assert.equal(state.worlds.find(w=>w.name==='旧场景分支').scene.place,'图书馆');
  assert.equal(state.worlds.find(w=>w.name==='旧场景分支').sceneEvents.length,1);
  const branch = state.worlds.find(world => world.id !== 'base');
  assert.equal(branch.scene.place, '车站');
  assert.equal(branch.sceneEvents.length, 2);
  assert.equal(state.conversations.find(role => role.world === branch.id).messages.length, 4);
  assert.equal(state.posts.find(p=>p.text==='分支动态回归').comments[0].text,'动态评论回归');
  const moment=state.posts.find(p=>p.text==='补写图片说明');
  assert.ok(moment.liked&&moment.saved&&/^[a-f0-9]{64}$/.test(moment.photoKey));
  assert.equal(moment.comments[0].text,'图片还在');
  const keys = await readdir(join(profile, 'credentials'));
  assert.equal(keys.length, 1);
  assert.ok(!(await readFile(join(profile, 'credentials', keys[0]))).includes('smoke-local-token'));
  const chatCalls=logged.filter(r=>!r.body?.messages?.[0]?.content?.includes('审核角色会话'));
  assert.ok(logged.length>chatCalls.length);
  assert.equal(state.chapters.length,1);assert.equal(state.chapters[0].refs.length,1);
  assert.equal(chatCalls.filter(r=>r.body?.messages?.[0]?.content?.includes('这是群聊')).length,3);
  const privateRequest=chatCalls.find(r=>r.body?.messages?.at(-1)?.content==='我们私聊跟进');
  assert.match(privateRequest.body.messages[0].content, /测试交流群.*@老师 请看这条群消息/);
  assert.ok(state.readMentions.length>0);
  assert.ok(logged.every(request => request.auth === 'Bearer smoke-local-token'));
  assert.match(chatCalls.find(r=>r.body?.messages?.at(-1)?.content==='我们进入咖啡厅').body.messages[0].content, /约在咖啡厅门口/);
  const resolved=chatCalls.find(r=>r.body?.messages?.at(-1)?.content==='我到了车站');
  assert.match(resolved.body.messages[0].content, /地点：车站/);
  assert.match(resolved.body.messages[0].content, /沿临街的连廊/);
  console.log('Desktop UI, encrypted API key, branch isolation, strict conflict and editable transition, local file entry, and moments passed.');
} finally {
  mock.closeAllConnections();
  mock.close();
}
