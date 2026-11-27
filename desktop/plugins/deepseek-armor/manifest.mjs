// 与 src-tauri/src/request_plugins.rs 中 Manifest::valid() / request_plugins() / apply_patch()
// 保持一致的本地校验。构建与测试共用，避免“本地通过、设备拒绝”。
const encoder=new TextEncoder();
export function utf8(value){return encoder.encode(value).length}

export const LIMITS=Object.freeze({
  hookBytes:12000,
  manifestBytes:16384,
  plugins:32,
  messages:100,
  messageBytes:240000,
});

const ID=/^[a-z0-9._-]{1,64}$/;
const RESERVED='kivotos.4a-request';
const EFFECT_KEYS=['nativeThinkingMode','toolPatch','headerPatch','maxTokens','traceFinish'];
const MANIFEST_KEYS=['schema','id','name','version','effects','hooks'];

/** serde 会按结构体顺序重新序列化，并跳过为 false 的开关；导出/体积换算都走这里。 */
export function normalizeManifest(manifest){
  const effects=manifest?.effects&&typeof manifest.effects==='object'?manifest.effects:{};
  const normalized={};
  if(effects.nativeThinkingMode!==undefined)normalized.nativeThinkingMode=effects.nativeThinkingMode;
  if(effects.toolPatch===true)normalized.toolPatch=true;
  if(effects.headerPatch===true)normalized.headerPatch=true;
  if(effects.maxTokens!==undefined)normalized.maxTokens=effects.maxTokens;
  if(effects.traceFinish===true)normalized.traceFinish=true;
  const out={schema:manifest?.schema,id:manifest?.id,name:manifest?.name,version:manifest?.version,effects:normalized};
  if(manifest?.hooks!==undefined)out.hooks=manifest.hooks;
  return out;
}

export function manifestBytes(manifest){return utf8(JSON.stringify(normalizeManifest(manifest)))}

/** 返回错误列表；空数组表示可以安装。 */
export function validateManifest(manifest){
  const errors=[];
  if(!manifest||typeof manifest!=='object'||Array.isArray(manifest))return ['清单必须是 JSON 对象'];
  for(const key of Object.keys(manifest))if(!MANIFEST_KEYS.includes(key))errors.push('未知字段 '+key);

  const {schema,id,name,version,hooks,effects}=manifest;
  if(schema!=='kivotos.plugin.v1'&&schema!=='kivotos.plugin.v2')errors.push('schema 必须是 kivotos.plugin.v1 或 kivotos.plugin.v2');
  if(typeof id!=='string'||!ID.test(id))errors.push('id 需为 1–64 个小写字母、数字、点、下划线或短横线');
  else if(id===RESERVED)errors.push('该 id 为宿主保留');
  if(typeof name!=='string'||!/\S/.test(name))errors.push('name 需要 1–80 个可读字符');
  else if([...name].length>80)errors.push('name 超过 80 个字符');
  if(typeof version!=='string'||!version||utf8(version)>32)errors.push('version 需为 1–32 字节');

  if(effects!==undefined){
    if(!effects||typeof effects!=='object'||Array.isArray(effects))errors.push('effects 必须是对象');
    else{
      for(const key of Object.keys(effects))if(!EFFECT_KEYS.includes(key))errors.push('effects 未知字段 '+key);
      const mode=effects.nativeThinkingMode;
      if(mode!==undefined&&!['allow','preset','forbid'].includes(mode))errors.push('nativeThinkingMode 只能是 allow、preset 或 forbid');
      if(effects.maxTokens!==undefined&&!(Number.isInteger(effects.maxTokens)&&effects.maxTokens>=1&&effects.maxTokens<=32768))errors.push('maxTokens 需为 1–32768 的整数');
      for(const key of ['toolPatch','headerPatch','traceFinish'])if(effects[key]!==undefined&&typeof effects[key]!=='boolean')errors.push(key+' 需为布尔值');
    }
  }

  if(schema==='kivotos.plugin.v1'){
    if(effects===undefined)errors.push('v1 清单必须声明 effects');
    if(hooks!==undefined)errors.push('v1 清单不接受 hooks');
    if(effects?.toolPatch||effects?.headerPatch)errors.push('toolPatch 与 headerPatch 只适用于 v2');
  }
  if(schema==='kivotos.plugin.v2'){
    if(!hooks||typeof hooks!=='object'||Array.isArray(hooks))errors.push('v2 清单必须声明 hooks');
    else{
      for(const key of Object.keys(hooks))if(key!=='beforeRequest'&&key!=='afterResponse')errors.push('hooks 未知字段 '+key);
      const bodies=[hooks.beforeRequest,hooks.afterResponse].filter(value=>value!==undefined);
      if(!bodies.length)errors.push('v2 至少声明 beforeRequest 或 afterResponse 之一');
      for(const [phase,body] of [['beforeRequest',hooks.beforeRequest],['afterResponse',hooks.afterResponse]]){
        if(body===undefined)continue;
        if(typeof body!=='string'){errors.push(phase+' 需为字符串');continue}
        if(!body.trim())errors.push(phase+' 不能为空');
        const bytes=utf8(body);
        if(bytes>LIMITS.hookBytes)errors.push(phase+' 超过 '+LIMITS.hookBytes+' 字节（当前 '+bytes+'）');
      }
    }
  }

  if(!errors.length&&manifestBytes(manifest)>LIMITS.manifestBytes)errors.push('清单超过 16 KiB');
  return errors;
}

/** 按 Rust 侧 patch_request 的规则检查一次请求补丁；返回错误列表。 */
export function validatePatch(patch){
  const errors=[];
  if(patch===null||patch===undefined)return errors;
  if(typeof patch!=='object'||Array.isArray(patch))return ['补丁必须是对象'];
  const allowed=['temperature','top_p','max_tokens','messages','patchId','headers','tools','tool_choice','stop','top_k','presence_penalty','frequency_penalty','reasoning_effort','extra_body'];
  for(const key of Object.keys(patch))if(!allowed.includes(key))errors.push('补丁字段无效 '+key);
  const temperature=patch.temperature,topP=patch.top_p;
  if(temperature!==undefined&&!(typeof temperature==='number'&&temperature>=0&&temperature<=2))errors.push('temperature 需在 0–2');
  if(topP!==undefined&&!(typeof topP==='number'&&topP>=0&&topP<=1))errors.push('top_p 需在 0–1');
  if(patch.messages!==undefined){
    const rows=patch.messages;
    if(!Array.isArray(rows)||rows.length<1||rows.length>LIMITS.messages)errors.push('messages 需为 1–'+LIMITS.messages+' 项');
    else{
      for(const row of rows){
        if(!row||typeof row!=='object'||Array.isArray(row)){errors.push('消息项必须是对象');break}
        if(Object.keys(row).length!==2){errors.push('消息项只能含 role 与 content');break}
        if(!['system','assistant','user'].includes(row.role)){errors.push('消息 role 无效');break}
        if(typeof row.content!=='string'){errors.push('消息 content 需为字符串');break}
      }
      const total=rows.reduce((sum,row)=>sum+(typeof row?.content==='string'?utf8(row.content):0),0);
      if(total>LIMITS.messageBytes)errors.push('消息正文合计超过 240000 字节');
    }
  }
  if(patch.patchId!==undefined){
    if(typeof patch.patchId!=='string'||!patch.patchId||utf8(patch.patchId)>128)errors.push('patchId 需为 1–128 字节');
  }
  return errors;
}
