// Explicit EJS calls run in the calling script's existing document and see its floor.
export function templateService(host,api){
  const compiled=new Map();
  let retained=0,initialSignature='';
  const initial=api[Symbol.for('kivotos.template-initial')]??={};
  function refreshInitial(){
    const inputs=api[Symbol.for('kivotos.book-templates')]?.inputs().filter(row=>row.stage==='initial')??[];
    const key=JSON.stringify(inputs.map(row=>[row.name,row.e.uid,row.text]));
    if(key===initialSignature)return;
    const defaults={};
    for(const row of inputs){
      let value;try{value=JSON.parse(row.text)}catch{value=YAML.parse(row.text)}
      if(!_.isPlainObject(value))throw Error('初始变量需要 JSON 或 YAML 对象 '+row.e.name);
      _.mergeWith(defaults,value,(_previous,next)=>Array.isArray(next)?_.cloneDeep(next):undefined);
    }
    for(const k of Object.keys(initial))delete initial[k];
    Object.assign(initial,defaults);initialSignature=key;
  }
  function allVariables(end){
    if(end===undefined)return api.getAllVariables();
    if(!Number.isInteger(end))throw Error('楼层编号无效');
    const rows=host.current.rows,index=end<0?rows.length+end:end;
    const result={};
    for(const type of ['global','character',...(host.script.messageId?[]:['script']),'chat'])_.merge(result,api.getVariables({type}));
    for(const row of rows.slice(0,Math.max(0,index+1)))_.merge(result,host.current.shared?.message?.[row.id]??{});
    return result;
  }
  async function prepareContext(extra={},end){
    refreshInitial();
    const variables=_.merge({},initial,allVariables(end));
    const rows=host.current.rows;
    const last=end??(host.script.messageId?api.getCurrentMessageId():rows.length-1);
    const through=last<0?rows.length+last:last;
    function scope(name,withMsg,read){
      if(name==='cache'||name==='initial')return null;
      if(name==='local')return {type:'chat'};
      if(name==='global')return {type:'global'};
      if(name!=='message')throw Error('未知模板变量作用域 '+name);
      let id=through;
      if(typeof withMsg==='number')id=withMsg<0?rows.length+withMsg:withMsg;
      else if(withMsg?.role&&withMsg.role!=='any')id=rows.slice(0,through+1).findLastIndex((row)=>(row.role??(row.system?'system':row.mine?'user':'assistant'))===withMsg.role);
      if(read)while(id>=0&&!host.current.shared?.message?.[rows[id]?.id])id--;
      return id<0||!rows[id]?undefined:{type:'message',message_id:id};
    }

    function options(o){
      if(typeof o!=='string')return o??{};
      if(['cache','global','local','message','initial'].includes(o))return {scope:o};
      if(['old','new','fullcache'].includes(o))return {results:o};
      if(['nx','xx','nxs','xxs','n'].includes(o))return {flags:o};
      return {defaults:o};
    }
    function getvar(key,opt){
      const o=options(opt),place=o.scope??'cache',where=scope(place,o.withMsg,true);
      const data=where?api.getVariables(where):place==='cache'?variables:place==='initial'?initial:{};
      const value=key==null?data:_.get(data,key,o.defaults);
      const item=o.index==null?value:_.get(value,o.index,o.defaults);
      return o.clone?_.cloneDeep(item):item;
    }
    function setvar(key,value,opt){
      const o=options(opt),place=o.scope??'message',where=scope(place,o.withMsg,false);
      const data=where?api.getVariables(where):place==='initial'?initial:place==='cache'?variables:null;
      if(!data||key==null)return undefined;
      const path=o.index==null?_.toPath(key):[..._.toPath(key),..._.toPath(o.index)];
      const exists=_.has(o.flags==='nxs'||o.flags==='xxs'?variables:data,path);
      if((o.flags==='nx'||o.flags==='nxs')&&exists||(o.flags==='xx'||o.flags==='xxs')&&!exists)return;
      const old=_.get(data,path);
      if(o.merge&&value&&typeof value==='object')value=_.merge({},old,value);
      function write(obj){if(value===undefined)_.unset(obj,path);else _.set(obj,path,value)}
      write(data);if(data!==variables)write(variables);
      if(where)api.replaceVariables(data,where);
      return o.results==='old'?old:o.results==='fullcache'?variables:value;
    }
    function incvar(key,step=1,opt){
      const o=options(opt);
      const current=getvar(key,{...o,scope:o.inscope??o.scope,defaults:o.defaults??0});
      return setvar(key,Math.min(o.max??Infinity,Math.max(o.min??-Infinity,Number(current)+Number(step))),{...o,scope:o.outscope??o.scope});
    }
    const messages=role=>rows.filter(r=>!role||(r.role??(r.system?'system':r.mine?'user':'assistant'))===role).map(r=>r.text);
    function getChatMessages(start=rows.length,endOrRole,role){
      const all=messages(typeof endOrRole==='string'?endOrRole:role);
      return typeof endOrRole==='number'?all.slice(start,endOrRole):start<0?all.slice(start):all.slice(0,start);
    }
    const env={...variables,user:host.current.user,userName:host.current.user,char:host.current.name,charName:host.current.name,
      chatId:host.current.room,characterId:api.getCurrentCharacterId(),lastMessageId:api.getLastMessageId(),
      variables,_:globalThis._,getvar,setvar,incvar,decvar:(key,step=1,opt)=>incvar(key,-step,opt),unsetvar:(key,opt)=>setvar(key,undefined,opt),
      getVariable:getvar,setVariable:setvar,increaseVariable:incvar,getChatMessage:(idx,role)=>messages(role).at(idx)??'',getChatMessages,
      execute:command=>api.triggerSlash(command),...extra};
    return includeContext(env,extra.world_info?.world??null,[]);
  }
  function includeContext(env,currentBook,ancestors){
    const matches=(name,title)=>name===title||(title instanceof RegExp&&new RegExp(title.source,title.flags).test(name));
    async function render(id,body,book,data){
      if(ancestors.includes(id))throw Error('模板循环引用 '+id);
      const child=includeContext({...env,...data},book,[...ancestors,id]);
      return evalTemplate(body,child);
    }
    async function getwi(book,title,data){
      if(title==null||typeof title==='object'&&!(title instanceof RegExp)){data=title;title=book;book=null}
      const refs=api.getCharWorldbookNames('current');
      const names=book?[book]:[currentBook,refs.primary,...refs.additional,api.getChatWorldbookName('current'),...api.getGlobalWorldbookNames()];
      const available=api.getWorldbookNames();
      for(const name of new Set(names)){
        if(!available.includes(name))continue;
        const entry=(await api.getWorldbook(name)).find(e=>e.uid===title||matches(e.name,title));
        if(entry)return render(JSON.stringify(['book',name,entry.uid]),entry.content,name,data);
      }
      return '';
    }
    async function getpreset(title,data){
      const entry=api.getPreset('in_use').prompts.find(e=>matches(e.name,title)||e.id===title);
      return entry?render(JSON.stringify(['preset',entry.id]),entry.content??'',currentBook,data):'';
    }
    return {...env,getwi,getWorldInfo:getwi,getpreset,getPresetPrompt:getpreset};
  }
  function renderSource(code,options){
    const {delimiter='%',openDelimiter='<',closeDelimiter='>',rmWhitespace=false,_with=true}=options;
    const parser=new ejs.Template(code,{compileDebug:false,delimiter,openDelimiter,closeDelimiter,rmWhitespace});
    parser.generateSource();
    return 'async function(locals,escapeFn,include){var __output="";function __append(s){if(s!=null)__output+=s}'+
      (_with?'with(locals||{}){\n':'\n')+parser.source+(_with?'\n}':'')+'\nreturn __output}';
  }
  function compile(code,options){
    const key=JSON.stringify([code,options.delimiter,options.openDelimiter,options.closeDelimiter,options.rmWhitespace,options._with]);
    if(compiled.has(key))return compiled.get(key);
    const slot='kivotos-ejs-'+crypto.randomUUID();
    const script=document.createElement('script');
    script.text='globalThis['+JSON.stringify(slot)+']='+renderSource(code,options);
    let problem;
    const capture=event=>{problem=event.message;event.preventDefault();event.stopImmediatePropagation()};
    window.addEventListener('error',capture,true);
    let fn;
    try{document.head.append(script);fn=globalThis[slot]}
    finally{script.remove();delete globalThis[slot];window.removeEventListener('error',capture,true)}
    if(typeof fn!=='function')throw SyntaxError(problem||'EJS 模板语法错误');
    if(key.length<=256000){
      while(compiled.size>=16||retained+key.length>256000){const first=compiled.keys().next().value;compiled.delete(first);retained-=first.length}
      compiled.set(key,fn);retained+=key.length;
    }
    return fn;
  }
  async function evalTemplate(code,context,options={}){
    const env=context??await prepareContext();
    const include=env.include??(()=>{throw Error('当前模板缺少 include 中指定的模板')});
    return compile(String(code),options).call(options.context??env,env,options.escapeFunction??ejs.escapeXML,include);
  }
  const loadedEntries=new Map();
  async function preload(){
    const rows=api[Symbol.for('kivotos.book-templates')]?.inputs()??[];
    const keys=new Set();
    refreshInitial();
    for(const {name,e,stage,text,tags} of rows){
      if(stage==='initial')continue;
      const key=JSON.stringify([name,e.uid]);keys.add(key);
      if(loadedEntries.get(key)===text)continue;
      const context=await prepareContext({runType:'preload',world_info:{...e,comment:e.name,world:name}});
      let allowed=true;
      for(const cond of tags.get('if')??[]){
        if((await evalTemplate('<%= Boolean(await ('+cond+')) %>',context))!=='true'){allowed=false;break}
      }
      if(allowed&&text.includes('<%'))await evalTemplate(text,context);
      loadedEntries.set(key,text);
    }
    for(const key of loadedEntries.keys())if(!keys.has(key))loadedEntries.delete(key);
  }
  return {nativeTemplateVersion:1,preload,prepareContext,allVariables,evalTemplate,evaltemplate:evalTemplate,
    async getSyntaxErrorInfo(code){try{TavernSyntax.parse('('+renderSource(String(code),{})+')',{ecmaVersion:'latest',sourceType:'script'});return ''}catch(e){return String(e.message??e)}}};
}
