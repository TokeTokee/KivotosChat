import test from 'node:test';
import assert from 'node:assert/strict';
import {installRegistry} from './registry.mjs';
import {installCharacters} from './characters.mjs';

function registry(){
  let catalog={scripts:[],registry:{},revision:null},version=0;
  const host={current:{name:'A'},features:{hostVersion:'KivotosChat test'},post(){},
    async request(_,q){
      if(q.kind==='registry.write'){
        assert.equal(q.revision,catalog.revision);
        catalog={scripts:q.scripts,registry:q.registry,revision:String(++version)};
      }
      return structuredClone(catalog);
    }};
  const api={loadPreset:()=>true,getLoadedPresetName:()=>'default'};
  return {api,setup:installRegistry(host,api,()=>{}),catalog:()=>structuredClone(catalog)};
}
test('native script trees isolate group/character/preset identities and preserve folders including empty ones',async()=>{
  const {api,catalog,setup}=registry();await setup();
  const node={type:'script',id:'s',name:'demo',enabled:true,content:'void 0'};
  const character={type:'character'},global={type:'global'};
  await api.replaceScriptTrees([{type:'folder',id:'f',name:'folder',enabled:false,scripts:[node]},{type:'folder',id:'e',name:'empty',scripts:[]}],character);
  await api.replaceScriptTrees([node],global);
  assert.deepEqual(api.getScriptTrees(character).map(r=>r.id),['f','e']);
  assert.equal(catalog().scripts.find(s=>s.cardOwner==='A').folderOff,true);
  const changed=api.updateScriptTreesWith(rows=>rows.map(r=>({...r,name:'changed'})),global);
  assert.equal(changed[0].name,'changed');assert.equal(api.getScriptTrees(global)[0].name,'changed');
  await api.updateScriptTreesWith(async rows=>rows.map(r=>({...r,name:'saved'})),global);
  assert.equal(catalog().scripts.find(s=>!s.cardOwner).name,'saved');
});
test('standalone browser extension install, update, reinstall and removal modify the same native catalog',async t=>{
  const {api,catalog,setup}=registry();await setup();
  let version='v1';
  t.mock.method(globalThis,'fetch',async url=>new Response(String(url).endsWith('/manifest.json')
    ?JSON.stringify({display_name:'Script sample',js:'index.js'}):'document.title="'+version+'"'));
  const url='https://addons.example/sample/manifest.json';
  assert.equal((await api.installExtension(url,'global')).status,403);
  assert.equal((await api.installExtension(url,'local')).ok,true);
  assert.equal(catalog().scripts[0].enabled,false);assert.match(catalog().scripts[0].content,/v1/);
  assert.equal(api.getExtensionType('third-party/sample'),'local');
  const info=await api.getExtensionInstallationInfo('sample');assert.equal(info.is_up_to_date,true);
  version='v2';assert.equal((await api.getExtensionInstallationInfo('sample')).is_up_to_date,false);
  assert.ok((await api.updateExtension('sample')).ok);
  assert.match(catalog().scripts[0].content,/v2/);assert.equal((await api.reinstallExtension('sample')).ok,true);
  assert.ok((await api.uninstallExtension('sample')).ok);assert.equal(catalog().scripts.length,0);assert.equal(api.isInstalledExtension('sample'),false);
});
test('character reader preserves native ids, duplicate name resolution and legacy source fields',async()=>{
  const rows=[{id:'a',name:'same',data:{name:'same',description:'first'},avatar:'data:image/png;base64,AA=='},{id:'b',name:'same',data:{name:'same',description:'second'},avatar:''}];
  const api={},host={script:{content:'RawCharacter'},current:{room:'a:dialogue'},post(){},request:async(_,q)=>q.kind==='characters.list'?{rows:rows.map(({id,name})=>({id,name}))}:rows.find(s=>s.id===q.id)};
  await installCharacters(host,api,()=>{})();
  assert.deepEqual(api.getCharacterIds(),['a.png','b.png']);assert.equal(api.getCurrentCharacterId(),'a.png');assert.equal((await api.getCharacter('current')).description,'first');
  await assert.rejects(api.getCharacter('same'),/同名/);
  assert.equal(api.RawCharacter.findIndex('b.png'),1);
  assert.equal(api.RawCharacter.find({name:'b'}).description,'second');
  assert.equal(api.getCharAvatarPath('a.png'),rows[0].avatar);
});

test('extension snapshots nested entry, shared module and CSS; a failed update keeps the working entry',async t=>{
  const {api,catalog,setup}=registry();await setup();
  const root='https://local.example/demo/',files=new Map([
    ['manifest.json',JSON.stringify({display_name:'Demo',js:'dist/main.js',css:'style/theme.css'})],
    ['dist/main.js',"import '../common.js'"],['common.js',"export const n=1"],
    ['style/theme.css',`@import 'layout.css'; .icon{background:url('../pic/hero.png')} .title::after{content:'url(keep)'}`]
  ]);
  t.mock.method(globalThis,'fetch',async url=>files.has(String(url).slice(root.length))?new Response(files.get(String(url).slice(root.length))):new Response('',{status:404}));
  assert.equal((await api.installExtension(root+'manifest.json','local')).ok,true);
  const before=catalog(),source=before.scripts[0].content;
  assert.ok(source.includes(root+'common.js')&&source.includes(root+'pic/hero.png')&&source.includes(root+'style/layout.css'));
  assert.ok(source.includes('url(keep)'));
  files.set('common.js',' '.repeat(1200001));
  assert.equal((await api.updateExtension('demo')).ok,false);
  assert.deepEqual(catalog(),before);
});
