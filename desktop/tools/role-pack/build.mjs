import {readFile,writeFile} from 'node:fs/promises';
const at=p=>new URL(p,import.meta.url);
const read=p=>readFile(at(p),'utf8');
const template=await read('index.template.html');
const license=await read('../../node_modules/fflate/LICENSE');
const library=await read('../../node_modules/fflate/umd/index.js');
await writeFile(at('Role-Pack-Builder.html'),template.replace('/* FFLATE_LIBRARY */',()=> '/* fflate\n'+license+'*/\n'+library));
