import {wrapClassic} from './compat-fetch.mjs';
export function installCardScripts(host, api, modules) {
  globalThis[Symbol.for('kivotos.card-scripts.v1')] = async () => {
    const bindings = new Map();
    globalThis[Symbol.for('kivotos.card-bindings')]=bindings;
    const scripts=host.script.companions.filter(s=>s.cardOwner===host.script.cardOwner && s.cardGroup===host.script.cardGroup && s.enabled);
    await Promise.all(scripts.map(async script=>{
      const id=script.sourceId??script.id;
      const key={bucket:'card-script-state',name:script.id};
      const holder=document.createElement('div');holder.setAttribute('data-card-controls','');document.querySelector('main').append(holder);
      try {
        const stored=await host.request('storage',{...key,action:'read'});
        let variables=structuredClone(stored?.value??script.data??{}), writes=Promise.resolve();
        const own=o=>o?.type==='script'&&(!o.script_id||o.script_id===id);
        const buttons=new Map();
        const local=Object.create(api);
        const redraw=rows=>{buttons.clear();holder.replaceChildren();for(const item of rows){
          buttons.set(item.name,item);if(item.visible===false)continue;
          const b=document.createElement('button');b.textContent=item.name;b.onclick=()=>api.eventEmit(local.getButtonEvent(item.name));holder.append(b);
        }};
        Object.assign(local,{getScriptId:()=>id,getScriptName:()=>script.name,getButtonEvent:n=>'button:'+script.id+':'+n,
          getScriptButtons:()=>structuredClone([...buttons.values()]),replaceScriptButtons:(items,legacy)=>redraw(items===id&&Array.isArray(legacy)?legacy:items),
          appendInexistentScriptButtons:(items,legacy)=>redraw([...buttons.values(),...(legacy??items).filter(b=>!buttons.has(b.name))]),
          getVariables:o=>own(o)?structuredClone(variables):api.getVariables(o),
          replaceVariables:(value,o)=>{if(!own(o))return api.replaceVariables(value,o);
            variables=structuredClone(value);const snapshot=variables;
            writes=writes.catch(()=>{}).then(()=>host.request('storage',{...key,action:'write',value:snapshot}));return writes},
          updateVariablesWith:(fn,o)=>{const value=fn(local.getVariables(o));if(value?.then)return value.then(v=>{local.replaceVariables(v,o);return v});local.replaceVariables(value,o);return value}
        });
        local.eventOnButton=(name,listener)=>api.eventOn(local.getButtonEvent(name),listener);
        local.insertVariables=(v,o)=>local.updateVariablesWith(old=>_.defaultsDeep(old,v),o);
        local.insertOrAssignVariables=(v,o)=>local.updateVariablesWith(old=>_.merge(old,v),o);
        local.deleteVariable=(path,o)=>{const v=local.getVariables(o),deleted=_.has(v,path);if(deleted){_.unset(v,path);local.replaceVariables(v,o)}return {variables:v,delete_occurred:deleted}};
        redraw(script.button?.enabled===false?[]:script.button?.buttons??script.buttons??[]);
        bindings.set(id,local);
        const source=modules.link(script.content),declared=new Set();
        function bind(node){
          if(!node)return;
          if(node.type==='Identifier')declared.add(node.name);
          else if(node.type==='ArrayPattern')node.elements.forEach(bind);
          else if(node.type==='ObjectPattern')node.properties.forEach(p=>bind(p.value??p.argument));
          else if(node.type==='RestElement')bind(node.argument);
          else if(node.type==='AssignmentPattern')bind(node.left);
        }
        for(const stmt of globalThis.TavernSyntax.parse(source,{ecmaVersion:'latest',sourceType:'module'}).body){
          const decl=stmt.declaration??stmt;bind(decl.id);
          decl.declarations?.forEach(v=>bind(v.id));decl.specifiers?.forEach(v=>bind(v.local));
        }
        const names=[...Object.keys(local),'TavernHelper'].filter(n=>!declared.has(n));
        local.TavernHelper=local;
        const head=names.length?'const {'+names.join(',')+'}=globalThis[Symbol.for("kivotos.card-bindings")].get('+JSON.stringify(id)+');\n':'';
        const src=head+wrapClassic(source);
        const url=URL.createObjectURL(new Blob([src],{type:'text/javascript'}));
        try{await import(url)}finally{URL.revokeObjectURL(url)}
      }catch(e){
        const error=document.createElement('p');error.setAttribute('role','status');
        error.textContent=script.name+' · '+String(e?.message??e);holder.append(error);
      }
    }));
  };
}
