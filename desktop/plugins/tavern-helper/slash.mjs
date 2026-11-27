// Parse syntax before expanding variables. Text returned by a prompt or a command is data.
function scanSlash(source,start,ending){
  const stack=[];
  let quote='';
  for(let i=start;i<source.length;i++){
    const ch=source[i],pair=source.slice(i,i+2);
    if(ch==='\\'){i++;continue}
    if(quote){if(ch===quote)quote='';continue}
    if(ch==='"'){quote=ch;continue}
    if(!stack.length&&(ending==='pipe'?ch==='|':/\s/.test(ch)))return i;
    if(pair==='{:'){stack.push(':}');i++;continue}
    if(stack.at(-1)===':}'&&pair===':}'){stack.pop();i++;continue}
    if(ch==='['||ch==='{'){stack.push(ch==='['?']':'}');continue}
    if(stack.length&&ch===stack.at(-1))stack.pop();
  }
  if(quote||stack.length)throw Error('命令中的引号、括号或闭包未闭合');
  return source.length;
}
function parseSlash(line){
  const head=/^\/([^\s|]+)\s*/.exec(line);
  if(!head)throw Error('需要以 / 开头的酒馆命令');
  const named=Object.create(null);
  let at=head[0].length;
  while(at<line.length){
    const key=/^([\w-]+)=/.exec(line.slice(at));if(!key)break;
    at+=key[0].length;
    const end=scanSlash(line,at,'space');
    named[key[1]]=line.slice(at,end);at=end;
    while(/\s/.test(line[at]??''))at++;
  }
  return {name:head[1],named,raw:line.slice(at)};
}
const slashText=value=>value==null?'':typeof value==='string'?value:JSON.stringify(value);
function plainSlash(text){
  if(/^[\[{]/.test(text))try{JSON.parse(text);return text}catch{}
  if(/^"(?:[^"\\]|\\.)*"$/.test(text))text=text.slice(1,-1);
  return text.replace(/\\([\\|" ])/g,'$1');
}
export function installSlash(host,api,context,observe){
  const commands=new Map(),local={type:'chat'},global={type:'global'};
  const get=(key,scope)=>{const data=api.getVariables(scope);return Object.hasOwn(data,key)?data[key]:undefined};
  const encode=slashText;
  const json=value=>{if(typeof value!=='string')return value;try{return JSON.parse(value)}catch{return value}};
  const safe=key=>{if(!key||['__proto__','prototype','constructor'].includes(key))throw Error('无效的变量名或索引');return key};
  function variable(op,key,value,index,scope){
    safe(key);const data=api.getVariables(scope),old=Object.hasOwn(data,key)?data[key]:'';
    if(op==='flush'){delete data[key];api.replaceVariables(data,scope);return ''}
    if(op==='get'){const obj=json(old);return encode(index===undefined?old:obj!=null&&typeof obj==='object'&&Object.hasOwn(obj,index)?obj[index]:'')}
    let next=value;
    if(op==='add'||op==='inc'||op==='dec'){
      const v=json(old),step=op==='add'?value:op==='inc'?1:-1;
      next=Array.isArray(v)?[...v,json(step)]:Number.isFinite(Number(old))&&Number.isFinite(Number(step))?Number(old)+Number(step):encode(old)+encode(step);
    }
    if(index!==undefined){
      safe(index);let obj=json(old);
      if(!obj||typeof obj!=='object')obj=/^\d+$/.test(index)?[]:{};
      if(Array.isArray(obj)&&(!/^(0|[1-9]\d*)$/.test(index)||+index>obj.length))throw Error('数组索引超出范围');
      obj[index]=next;next=obj;
    }
    data[key]=encode(next);api.replaceVariables(data,scope);return data[key];
  }
  const setByMacro=api.substituteMacros;
  const varsMacro=text=>text.replace(/(?<!\\)\{\{(get|inc|dec|set|add)(global)?var::([^{}]*?)\}\}/gi,(_,op,wide,tail)=>{
    const [key,...rest]=tail.split('::');op=op.toLowerCase();const value=variable(op,key,rest.join('::'),undefined,wide?global:local);
    return op==='set'||op==='add'?'':value;
  });
  api.substituteMacros=api.substitudeMacros=(text,...opts)=>setByMacro(varsMacro(String(text)),...opts);
  class Argument{
    constructor(props={}){Object.assign(this,props)}
    static fromProps(props){return new this(props)}
  }
  class NamedArgument extends Argument{
    constructor(name,description,typeList,isRequired=false,acceptsMultiple=false,defaultValue=undefined,enumList=[],enumProvider=null){
      super(typeof name==='object'?name:{name,description,typeList,isRequired,acceptsMultiple,defaultValue,enumList,enumProvider});
    }
  }
  class UnnamedArgument extends Argument{
    constructor(description,typeList,isRequired=false,acceptsMultiple=false,defaultValue=undefined,enumList=[],enumProvider=null){
      super(typeof description==='object'?description:{description,typeList,isRequired,acceptsMultiple,defaultValue,enumList,enumProvider});
    }
  }
  const invoke=async(name,named,body)=>{
    const c=commands.get(name);if(!c)throw Error('未注册命令 /'+name);
    const args={...named};
    for(const arg of c.namedArgumentList??[]){
      if(args[arg.name]===undefined&&arg.defaultValue!==undefined)args[arg.name]=arg.defaultValue;
      if(arg.isRequired&&args[arg.name]===undefined)throw Error('缺少命令参数 '+arg.name);
    }
    const values=[];if(c.splitUnnamedArgument)for(let i=0;i<body.length;){
      const end=scanSlash(body,i,'space');values.push(plainSlash(body.slice(i,end)));i=end;while(i<body.length&&/\s/.test(body[i]))i++;
    }
    return encode(await c.callback(args,c.splitUnnamedArgument?values:body));
  };
  const bus='kivotos:tavern-helper:slash-discovery',pending=new Map();
  let service='';
  class Command extends Argument{}
  context.ARGUMENT_TYPE=Object.fromEntries('STRING NUMBER RANGE BOOLEAN VARIABLE_NAME CLOSURE SUBCOMMAND LIST DICTIONARY'.split(' ').map(x=>[x,x.toLowerCase()]));
  Object.assign(context,{SlashCommand:Command,SlashCommandArgument:UnnamedArgument,SlashCommandNamedArgument:NamedArgument,
    SlashCommandParser:{addCommandObject(command){
      if(typeof command?.callback!=='function'||!command.name)throw Error('命令缺少名称或回调');
      for(const name of [command.name,...(command.aliases??[])])commands.set(String(name).toLowerCase(),command);
      if(!service&&api.initializeGlobal){service='Slash_'+crypto.randomUUID();api.initializeGlobal(service,{invoke}).catch(report)}
      return command;
    }}});
  function report(e){document.querySelector('output').textContent=String(e)}
  observe(bus,msg=>{
    if(msg?.op==='lookup'&&service&&commands.has(msg.name))host.post('event',{name:bus,args:[{op:'found',id:msg.id,service}]});
    if(msg?.op==='found')pending.get(msg.id)?.(msg.service);
  });
  async function custom(name,named,body){
    if(commands.has(name))return invoke(name,named,body);
    const id=crypto.randomUUID();
    const owner=await new Promise(resolve=>{
      const timer=setTimeout(()=>{pending.delete(id);resolve(null)},600);
      pending.set(id,value=>{clearTimeout(timer);pending.delete(id);resolve(value)});
      host.post('event',{name:bus,args:[{op:'lookup',name,id}]});
    });
    if(!owner)throw Error('当前会话未注册命令 /'+name);
    return (await api.waitGlobalInitialized(owner,2000)).invoke(name,named,body);
  }
  const arithmetic={
    add:ns=>ns.reduce((a,b)=>a+b,0), mul:ns=>ns.reduce((a,b)=>a*b,1),
    sub:([first,...rest])=>rest.reduce((a,b)=>a-b,first),
    div:([a,b])=>b?a/b:0, mod:([a,b])=>b?a%b:0, pow:([a,b])=>a**b,
    min:ns=>ns.reduce((a,b)=>Math.min(a,b)), max:ns=>ns.reduce((a,b)=>Math.max(a,b)),
    sin:([n])=>Math.sin(n), cos:([n])=>Math.cos(n), log:([n])=>Math.log(n),
    round:([n])=>Math.round(n), abs:([n])=>Math.abs(n), sqrt:([n])=>Math.sqrt(n)
  };
  const stop=Symbol('abort'),brk=Symbol('break'),ret=Symbol('return');
  const closure=s=>s.startsWith('{:')&&s.endsWith(':}')?s.slice(2,-2):null;
  const truth=v=>!['','false','0','off','no','null','undefined'].includes(String(v).toLowerCase());
  const compare=(a,b,rule)=>{
    if(rule==='not')return !truth(a);
    if(rule==='in'||rule==='nin')return String(a).toLowerCase().includes(String(b).toLowerCase())===(rule==='in');
    if(Number.isFinite(Number(a))&&Number.isFinite(Number(b))){a=Number(a);b=Number(b)}
    switch(rule){case 'eq':return a===b;case 'neq':return a!==b;case 'lt':return a<b;case 'gt':return a>b;case 'lte':return a<=b;case 'gte':return a>=b;default:throw Error('未知比较方式 '+rule)}
  };
  async function pipeline(code,scopes,parentPipe='',times='',level=0,signal){
    if(level>64)throw Error('命令闭包嵌套过深');
    let pipe=parentPipe,automatic=false;
    const find=k=>scopes.findLast(s=>s.has(k));
    const operand=s=>find(s)?.get(s)??get(s,local)??get(s,global)??s;
    const expand=s=>s.split(/(?<!\\)\{\{(pipe|timesIndex|(?:var|arg)::[^{}]+)\}\}/gi).map((part,i)=>{
      if(i%2===0)return api.substituteMacros(part).replace(/\\([{}])/g,'$1');
      const token=part.toLowerCase();
      if(token==='pipe')return pipe;
      if(token==='timesindex')return times;
      const k=token.startsWith('arg::')?part:part.slice(5);
      return find(k)?.get(k)??'';
    }).join('');
    const args=named=>new Map(Object.entries(named).map(([k,v])=>['arg::'+k,v]));
    const nested=async(s,idx=times,named={})=>{
      const body=(closure(s)??s).trim(),locals=args(named);
      const definition=parseSlash('/closure '+body);
      for(const [key,fallback] of Object.entries(definition.named))locals.set(key,named[key]??await decode(fallback));
      return pipeline(definition.raw,[...scopes,locals],pipe,idx,level+1,signal);
    };
    const decode=async s=>{
      if(s.startsWith('{:')&&s.endsWith(':}()'))return (await nested(s.slice(0,-2))).value;
      if(closure(s)!==null)return s;
      return expand(plainSlash(s));
    };
    for(let i=0;i<code.length;){
      signal?.throwIfAborted();
      const end=scanSlash(code,i,'pipe'),line=code.slice(i,end).trim(),breaker=code[end+1]==='|';
      i=end+(breaker?2:1);
      if(!line||line.startsWith('//')||line.startsWith('/#'))continue;
      if(line.startsWith('{:')&&line.endsWith(':}()')){
        const r=await nested(line.slice(0,-2));if(r.signal===stop||r.signal===brk)return r;
        pipe=breaker?'':encode(r.value);automatic=!breaker;continue;
      }
      const parsed=parseSlash(line),key=parsed.name,named=parsed.named;
      const shorthand=key.startsWith(':'),name=shorthand?'run':key.toLowerCase(),raw=shorthand?key.slice(1):parsed.raw;
      const namedRaw={...named};
      for(const k of Object.keys(named))if(k!=='else'&&!(name==='while'&&['left','right'].includes(k)))named[k]=await decode(named[k]);
      const structural=['times','let','var'].includes(name);
      const value=structural?'':raw?await decode(raw):automatic?pipe:'';
      let result='';
      const op=/^(get|set|inc|dec|add|flush)(global)?var$/.exec(name);
      if(op)result=variable(op[1],named.key??value,value,named.index,op[2]?global:local);
      else if(name.startsWith('qr-')&&api[Symbol.for('kivotos.quick-replies')]){
        result=await api[Symbol.for('kivotos.quick-replies')].command(name,named,value);
      }else if(Object.hasOwn(arithmetic,name)){
        const input=json(value);
        const parts=Array.isArray(input)?input:String(value).trim().split(/\s+/);
        const numbers=parts.filter(n=>n!=='').map(n=>Number(operand(n))).filter(n=>!Number.isNaN(n));
        result=numbers.length?arithmetic[name](numbers):0;
        if(Number.isNaN(result))result=0;
      }else switch(name){
        case 'pass':result=value;break;
        case 'echo':document.querySelector('output').textContent=value;result=value;break;
        case 'setinput':{
          const input=typeof document!=='undefined'?document.getElementById('send_textarea'):null;
          if(input)input.value=value;
          host.post('draft',value);break;
        }
        case 'send':case 'sendas':{
          let speaker=named.name??host.current.user,body=value;
          if(name==='sendas'&&!named.name){const n=body.indexOf('\n');if(n<1)throw Error('/sendas 需要角色名');speaker=body.slice(0,n);body=body.slice(n+1)}
          await api.createChatMessages([{role:name==='send'?'user':'assistant',name:speaker,message:body}]);break;
        }
        case 'hide':case 'unhide':{
          const floors=api.getChatMessages(value||'-1').filter(r=>!named.name||r.name===named.name);
          await api.setChatMessages(floors.map(r=>({message_id:r.message_id,is_hidden:name==='hide'})));break;
        }
        case 'getchatbook': result=await api.getOrCreateChatLorebook(named.name);break;
        case 'getcharbook':{
          const books=api.getCharWorldbookNames(value||'current'),type=named.type??'primary';
          result=type==='all'?[books.primary,...books.additional].filter(Boolean):type==='additional'?books.additional:books.primary??'';break;
        }
        case 'createentry':{
          const added=await api.createWorldbookEntries(named.file,[{name:named.key??'',content:value,strategy:{type:'selective',keys:named.key?[named.key]:[]}}]);
          result=added.new_entries[0].uid;break;
        }
        case 'getentryfield':case 'findentry':{
          const book=await context.loadWorldInfo(named.file),rows=Object.values(book?.entries??{});
          const field=named.field??(name==='findentry'?'key':'content');safe(field);
          if(name==='getentryfield'){
            const entry=rows.find(e=>String(e.uid)===value);
            result=entry&&Object.hasOwn(entry,field)?api.substituteMacros(encode(entry[field])):'';
          }else{
            const q=value.toLowerCase(),texts=r=>[].concat(r[field]??[]).map(x=>String(x).toLowerCase());
            result=(rows.find(r=>texts(r).includes(q))??rows.find(r=>texts(r).some(s=>s.includes(q))))?.uid??'';
          }
          break;
        }
        case 'is-mobile':result=String(host.features?.hostVersion??'').includes('Android');break;
        case 'trigger':await host.request('records',{kind:'trigger'});break;
        case 'reload-page':await context.reloadCurrentChat();break;
        case 'input':case 'popup':case 'buttons':{
          const opts={...named};if(name==='buttons'){
            const labels=json(operand(named.labels??''));
            if(!Array.isArray(labels)||!labels.every(v=>typeof v==='string'))throw Error('buttons 的 labels 需要文本数组');
            Object.assign(opts,{okButton:false,cancelButton:true,customButtons:labels.map((text,i)=>({text,result:1001+i}))});
            const choice=await context.callGenericPopup(value,1,'',opts);result=labels[choice-1001]??'';
          }else{const picked=await context.callGenericPopup(value,name==='input'?3:1,named.default??'',opts);if(name==='input'&&typeof picked==='string')result=picked}
          break;
        }
        case 'let':case 'var':{
          const match=/^(\S+)(?:\s+([\s\S]+))?$/.exec(raw);if(!match)throw Error('缺少局部变量名');
          const k=expand(match[1]),scope=name==='let'?scopes.at(-1):find(k)??scopes.at(-1);
          if(match[2]!==undefined||name==='let')scope.set(k,match[2]===undefined?'':await decode(match[2]));
          result=scope.get(k)??'';break;
        }
        case 'if':{
          const branch=compare(operand(named.left??''),operand(named.right??''),named.rule??'eq')?value:named.else===undefined?'':await decode(named.else);
          if(branch){const r=await nested(branch);if(r.signal===brk||r.signal===stop)return r;result=r.value}break;
        }
        case 'times':case 'while':{
          const split=name==='times'?/^(\S+)\s+([\s\S]+)$/.exec(raw):null;
          if(name==='times'&&!split)throw Error('/times 需要次数和命令');
          const count=split?Number(operand(await decode(split[1]))):Infinity,body=split?await decode(split[2]):value;
          if(split&&(!Number.isSafeInteger(count)||count<0))throw Error('次数无效');
          for(let n=0;n<count;n++){
            if(name==='while'&&!compare(operand(await decode(namedRaw.left??'')),operand(await decode(namedRaw.right??'')),named.rule??'eq'))break;
            if(n>=100&&named.guard!=='off')break;
            if(n%20===19)await new Promise(resolve=>setTimeout(resolve,0));
            const r=await nested(body,String(n));if(r.signal===stop)return r;if(r.signal===brk)break;
          }
          break;
        }
        case 'abort':return {value:undefined,signal:stop};
        case 'break':return {value,signal:brk};
        case 'return':return {value,signal:ret};
        case 'qr':case 'run':{
          const local=name==='run'?find(value)?.get(value):null;
          if(local!=null||name==='run'&&(closure(value)!=null||value.startsWith('/'))){
            const r=await nested(local??value,times,named);if(r.signal===stop)return r;result=r.value;break;
          }
          const item=await api[Symbol.for('kivotos.quick-replies')]?.resolve(value,name==='qr');
          if(!item?.row)throw Error('找不到快捷回复 '+value);
          const code=item.row.message;
          if(code.startsWith('/')){
            const r=await pipeline(code,[...scopes,new Map(Object.entries(named).map(([k,v])=>['arg::'+k,v]))],pipe,times,level+1,signal);
            if(r.signal===stop)return r;result=r.value;
          }else if(item.set.disableSend)host.post('draft',expand(code));
          else{await api.createChatMessages([{role:'user',message:expand(code)}]);await host.request('records',{kind:'trigger'})}
          break;
        }
        case 'delay':{const ms=Number(value);if(!Number.isFinite(ms)||ms<0)throw Error('等待时间无效');await new Promise((resolve,reject)=>{
          const abort=()=>{clearTimeout(timer);reject(signal.reason??new DOMException('Aborted','AbortError'))};
          const timer=setTimeout(()=>{signal?.removeEventListener('abort',abort);resolve()},ms);
          signal?.addEventListener('abort',abort,{once:true});if(signal?.aborted)abort()
        });break}
        case 'len':{const v=json(operand(value));result=typeof v==='number'?String(v).length:Array.isArray(v)||typeof v==='string'?v.length:v&&typeof v==='object'?Object.keys(v).length:0;break}
        case 'rand':{
          const from=Number(named.from??0),to=Number(named.to??(value||1)),n=from+Math.random()*(to-from);
          result=['ceil','floor','round'].includes(named.round)?Math[named.round](n):n;break;
        }
        case 'sort':{
          const v=json(value);
          const compare=(a,b)=>typeof a!==typeof b?compare(typeof a,typeof b):a>b?1:a<b?-1:0;
          if(Array.isArray(v))result=v.sort(compare);
          else if(v&&typeof v==='object')result=Object.keys(v).sort((a,b)=>named.keysort==='false'?compare(v[a],v[b]):compare(a,b));
          else result=value;
          break;
        }
        case 'messages':{const rows=api.getChatMessages(value||'0-'+api.getLastMessageId());result=rows.map(r=>named.names==='off'?r.message:r.name+': '+r.message).join('\n');break}
        case 'gen':result=await api.generate({user_input:value});break;
        case 'genraw':result=await api.generateRaw({ordered_prompts:['user_input'],user_input:value});break;
        default:
          result=await custom(name,named,value);
      }
      signal?.throwIfAborted();pipe=breaker?'':encode(result);automatic=!breaker;
    }
    return {value:pipe};
  }
  api.triggerSlash=async command=>(await pipeline(String(command),[new Map()])).value;
  context.executeSlashCommandsWithOptions=async (command,options={})=>{
    const signal=options.signal??options.abortController?.signal??options._abortController?.signal;
    try{const r=await pipeline(String(command),[new Map()],'','',0,signal);
      return {pipe:r.value,isAborted:r.signal===stop}
    }catch(e){if(!signal?.aborted)throw e;return {pipe:'',isAborted:true,abortReason:String(signal.reason??'')}}
  };
}
