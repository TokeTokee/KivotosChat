// Attach the matching DOM compiler to the shared Vue runtime in the script panel.
function installVueTemplates(vue){
  function compile(template,options={}){
    if(template?.nodeType)template=template.innerHTML;
    if(typeof template!=='string')throw TypeError('Vue 模板必须是 HTML 或 DOM 节点');
    if(template.startsWith('#')){
      const node=document.querySelector(template);
      if(!node)throw Error('找不到 Vue 模板 '+template);
      template=node.innerHTML;
    }
    const {code}=globalThis.VueCompilerDOM.compile(template,{
      hoistStatic:true,isCustomElement:name=>!!globalThis.customElements?.get(name),...options
    });
    const key='kivotos-vue-'+crypto.randomUUID(),script=document.createElement('script');
    script.text='globalThis['+JSON.stringify(key)+']=(function(Vue){\n'+code+'\n})(globalThis.Vue)';
    try{
      document.head.append(script);
      const render=globalThis[key];
      if(typeof render!=='function')throw Error('Vue 模板未生成渲染函数');
      render._rc=true;return render;
    }finally{delete globalThis[key];script.remove()}
  }
  vue.registerRuntimeCompiler(compile);vue.compile=compile;
}