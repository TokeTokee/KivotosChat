// The panel is already inside the native composer. Keep the dialog in its normal flow
// so the host's ResizeObserver makes room for controls on a phone.
export function installPopup(context){
  const type={TEXT:1,CONFIRM:2,INPUT:3,DISPLAY:4,CROP:5};
  const result={AFFIRMATIVE:1,NEGATIVE:0,CANCELLED:null};
  for(let i=1;i<=9;i++)result['CUSTOM'+i]=1000+i;
  const stack=[];
  function contentInto(root,content){
    if(content instanceof Node){root.append(content);return}
    if(content?.jquery){root.append(...content.toArray());return}
    const t=document.createElement('template');t.innerHTML=String(content??'');
    for(const node of t.content.querySelectorAll('*')){
      if(!/^(b|i|em|strong|small|span|p|br|h[1-6]|pre|code|ul|ol|li|blockquote|hr)$/.test(node.localName)){node.replaceWith(document.createTextNode(node.textContent));continue}
      for(const attr of [...node.attributes])node.removeAttribute(attr.name);
    }
    root.append(t.content);
  }
  class Popup{
    constructor(content,kind,defaultInput='',options={}){
      if(![1,2,3,4].includes(kind))throw Error('当前支持文字、确认、输入与展示弹窗');
      this.type=kind;this.options=options;this.initial=defaultInput??'';this.inputs=[];
      this.dlg=document.createElement('dialog');this.dlg.className='th-dialog';
      this.dlg.style.cssText='position:static;box-sizing:border-box;width:100%;max-width:100%;max-height:232px;overflow:auto;margin:4px 0;padding:10px;border:1px solid #8393a8;border-radius:8px;color:inherit;background:Canvas';
      this.content=document.createElement('div');contentInto(this.content,content);this.dlg.append(this.content);
      if(kind===type.INPUT){
        this.mainInput=document.createElement('textarea');this.mainInput.rows=Math.max(1,Math.min(8,Number(options.rows)||1));
        this.mainInput.value=this.initial;this.mainInput.placeholder=options.placeholder??'';this.mainInput.style.cssText='display:block;width:100%;box-sizing:border-box;margin:6px 0;font:inherit';
        this.mainInput.setAttribute('aria-label',this.content.textContent||'输入');this.dlg.append(this.mainInput);
      }
      for(const item of options.customInputs??[]){
        const label=document.createElement('label'),input=document.createElement(item.type==='textarea'?'textarea':'input');
        if(input.tagName==='INPUT')input.type=item.type??'checkbox';input.id=item.id;input.checked=!!item.defaultState;input.value=item.defaultValue??'';
        label.append(input,document.createTextNode(item.label));this.dlg.append(label);this.inputs.push(input);
      }
      const buttons=document.createElement('div');buttons.style.cssText='display:flex;gap:4px;flex-wrap:wrap;justify-content:flex-end;margin-top:5px';this.dlg.append(buttons);
      const add=(text,code,action)=>{const button=document.createElement('button');button.type='button';button.textContent=text;button.dataset.result=String(code);
        button.onclick=async()=>{try{await action?.();if(code!==undefined)await this.complete(code)}catch(e){this.fail(e)}};buttons.append(button);return button};
      const extras=(options.customButtons??[]).map((v,i)=>typeof v==='string'?{text:v,result:i+2}:v);
      for(const v of extras.filter(v=>!v.appendAtEnd))add(v.text,v.result,v.action);
      if(options.cancelButton??[type.CONFIRM,type.INPUT,type.DISPLAY].includes(kind))this.cancelButton=add(typeof options.cancelButton==='string'?options.cancelButton:'取消',kind===type.DISPLAY?null:0);
      if(options.okButton??kind!==type.DISPLAY)this.okButton=add(typeof options.okButton==='string'?options.okButton:'确定',1);
      for(const v of extras.filter(v=>v.appendAtEnd))add(v.text,v.result,v.action);
      this.dlg.addEventListener('keydown',e=>{
        if(e.key==='Escape'&&options.allowEscapeClose!==false){e.preventDefault();this.completeCancelled().catch(error=>this.fail(error))}
        if(e.key==='Enter'&&!e.isComposing&&e.target===this.mainInput&&(this.mainInput.rows===1||e.ctrlKey)){e.preventDefault();this.complete(options.defaultResult??1).catch(error=>this.fail(error))}
      });
    }
    show(){
      if(this.promise)return this.promise;
      this.previous=document.activeElement;this.promise=new Promise((ok,fail)=>{this.resolve=ok;this.reject=fail});
      if(stack.length)stack.at(-1).dlg.hidden=true;
      stack.push(this);document.body.append(this.dlg);this.dlg.setAttribute('open','');
      (this.mainInput??this.okButton??this.dlg.querySelector('button'))?.focus();
      Promise.resolve().then(()=>this.options.onOpen?.(this)).catch(e=>this.fail(e));return this.promise;
    }
    dispose(){
      this.dlg.remove();const i=stack.indexOf(this);if(i>=0)stack.splice(i,1);if(stack.length)stack.at(-1).dlg.hidden=false;
      if(this.previous?.isConnected)this.previous.focus();
    }
    fail(error){this.dispose();this.reject?.(error)}
    async complete(code){
      if(!this.promise||this.closing)return;
      this.closing=true;
      try{
        this.result=code;this.value=this.type===type.INPUT?(code>=1?this.mainInput.value:code===0?false:null):code;
        this.inputResults=new Map(this.inputs.map(el=>[el.id,['checkbox','radio'].includes(el.type)?el.checked:el.value]));
        if(await this.options.onClosing?.(this)===false){this.closing=false;return}
        await this.options.onClose?.(this);this.dispose();this.resolve(this.value);return this.value;
      }catch(e){this.fail(e);throw e}
    }
    completeAffirmative(){return this.complete(1)}completeNegative(){return this.complete(0)}completeCancelled(){return this.complete(null)}
  }
  const call=(content,kind,value,options)=>new Popup(content,kind,value,options).show();
  const titled=(header,text)=>{const div=document.createElement('div');if(header){const h=document.createElement('strong');h.textContent=header;div.append(h)}contentInto(div,text);return div};
  Popup.show={input:(h,t,v,o)=>call(titled(h,t),type.INPUT,v,o).then(x=>typeof x==='string'?x:null),
    confirm:(h,t,o)=>call(titled(h,t),type.CONFIRM,'',o),text:(h,t,o)=>call(titled(h,t),type.TEXT,'',o)};
  Object.assign(context,{Popup,POPUP_TYPE:type,POPUP_RESULT:result,callGenericPopup:call});
}
