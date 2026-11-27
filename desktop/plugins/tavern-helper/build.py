"""Build the independently importable JSON from the vendored libraries and adapter."""
import json
from pathlib import Path

root = Path(__file__).resolve().parent
aliases={"jquery":["jQuery","$"],"lodash":["_"],"toastr":["toastr"],"showdown":["showdown"],"schema-libraries":["z","zod","YAML"],"acorn":["TavernSyntax"],"ejs":["ejs"],"vue":["Vue"],"vue-compiler":["VueCompilerDOM"],"vue-router":["VueRouter"],"pinia":["Pinia"],"async-wait-until":["asyncWaitUntil"]}
libraries=[[keys,root.joinpath(name+".min.js").read_text(encoding="utf-8")] for name,keys in aliases.items()]
licenses=[root.joinpath(name+"-LICENSE.txt").read_text(encoding="utf-8") for name in ["jquery","lodash","toastr","showdown","module-lexer","zod","yaml","vue","vue-router","pinia","async-wait-until","ejs","acorn"]]
loader = root.joinpath('vue-templates.js').read_text(encoding='utf8')+'\n'+"""for(const [names,source] of """+json.dumps(libraries,ensure_ascii=False)+"""){
  function load(){
    for(const n of names)delete globalThis[n];
    const script=document.createElement('script');script.text=source;document.head.append(script);script.remove();
    if(names.includes('Vue'))installVueTemplates(globalThis.Vue);
    if(names.includes('z')&&!globalThis.z.z){
      const namespace=Object.assign({},globalThis.z);
      namespace.z=namespace;globalThis.z=globalThis.zod=namespace;
    }
  }
  for(const n of names)Object.defineProperty(globalThis,n,{enumerable:true,configurable:true,get(){load();return globalThis[n]},set(v){load();globalThis[n]=v}});
}"""
adapter = root.joinpath("runtime.mjs").read_text(encoding="utf-8")
for module, function in [("compat-fetch","installFetchFacade"),("card-scripts","installCardScripts"),("host-builtins","installBuiltins"),("template-service","templateService"),("event-delivery","installEventDelivery"),("frontend-api","installFrontendApi"),("web-storage","installWebStorage"),("slash","installSlash"),("quick-replies","installQuickReplies"),("popup","installPopup"),("context","installContext"),("display","installDisplay"),("registry","installRegistry"),("characters","installCharacters"),("personas", "installPersonas"), ("buttons", "installButtons"), ("variable-editor", "installVariableEditor"), ("alternatives", "installAlternatives"), ("media", "installMedia"), ("custom-model", "installCustomModel"),("vendor-model","vendorModel"), ("configuration", "installConfiguration"), ("library", "installLibrary"), ("resources", "installResources"), ("lorebook", "installLorebook"), ("shared", "installShared"), ("records", "installRecordApi"), ("interface", "installInterface"), ("generation", "installGeneration")]:
    line = f"import {{{function}}} from './{module}.mjs';"
    assert adapter.count(line) == 1
    adapter = adapter.replace(line, root.joinpath(module + ".mjs").read_text(encoding="utf-8"))
module = root.joinpath("module-linker.mjs").read_text(encoding="utf-8")
adapter=adapter.replace("import {wrapClassic} from './compat-fetch.mjs';","")
lexer = root.joinpath("lexer.asm.mjs").read_text(encoding="utf-8")
assert lexer.count("export function parse(")==1
module = module.replace("import {parse} from './lexer.asm.mjs';","const parse = (()=>{"+lexer.replace("export function parse(","function parse(")+";return parse})()")
adapter=adapter.replace("import {packageModules} from './module-linker.mjs';","").replace("import {installModuleLinker} from './module-linker.mjs';",module)
# Use the same CRC-checked PNG/JSON decoder as native contact import.
import subprocess
ts = (root.parents[1] / "src/cardContainer.ts").read_text(encoding="utf-8")
parser = subprocess.run(["node","--input-type=module","-e","import ts from 'typescript';import fs from 'node:fs';process.stdout.write(ts.transpile(fs.readFileSync(0,'utf8'),{target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.ES2022}))"],input=ts,text=True,encoding="utf-8",capture_output=True,cwd=root.parents[1],check=True).stdout
needle="import {characterCardText} from '../../src/cardContainer.ts';"
assert adapter.count(needle)==1
adapter=adapter.replace(needle,"const characterCardText = (()=>{"+parser.replace("export async function characterCardText","async function characterCardText")+";return characterCardText})()")
runtime = loader + "\n" + adapter
manifest = dict(schema="kivotos.chat-extension.v1", id="tavern-helper", name="酒馆助手兼容层", version="1.9.6-local", licenses=licenses, components=[{"id":k,"name":v} for k,v in [("fetchBridge","虚拟聊天请求桥"),("files","文件接口"),("presets","预设接口"),("worldinfo","世界书接口"),("quick-replies","快捷回复接口"),("chats","聊天记录接口"),("characters","角色接口"),("backends","已配置模型接口"),("extensions","扩展管理接口")]], runtime=runtime)
root.joinpath("tavern-helper.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
