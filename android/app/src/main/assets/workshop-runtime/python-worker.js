'use strict';
importScripts('pyodide.js');
self.onmessage=async event=>{
 let logs='';
 try{
  self.postMessage({progress:'runtime-loading'});
  const py=await loadPyodide({indexURL:new URL('./',self.location).href,stdout:s=>{if(logs.length<2000)logs+=s+'\n';},stderr:()=>{}});
  self.postMessage({progress:'pillow-loading'});await py.loadPackage('pillow');
  py.FS.mkdir('/output');py.FS.chdir('/output');
  self.postMessage({progress:'font-loading'});const fontResponse=await fetch(new URL('font.ttf',self.location).href);if(!fontResponse.ok)throw Error('bundled-font-unavailable');const fontBytes=new Uint8Array(await fontResponse.arrayBuffer());if(fontBytes.length<1024)throw Error('bundled-font-invalid');py.FS.writeFile('/font.ttf',fontBytes);
  const prelude=`import os, json, math, csv, io, random, statistics, zipfile
from PIL import Image, ImageDraw, ImageFont
OUTPUT_DIR = '/output'
FONT_PATH = '/font.ttf'
_kivotos_font_bytes = open('/font.ttf', 'rb').read()
def _kivotos_truetype(path, size=10, index=0, encoding='', layout_engine=None,
                       _original=ImageFont.truetype):
    try:
        return _original(path, size, index=index, encoding=encoding, layout_engine=layout_engine)
    except OSError as error:
        if 'out of memory' in str(error).lower():
            raise
        if not isinstance(path, (str, bytes, os.PathLike)):
            raise
        return _original(io.BytesIO(_kivotos_font_bytes), size, layout_engine=layout_engine)

ImageFont.truetype = _kivotos_truetype

_kivotos_font_cache = {}
def font(size):
    size = int(size)
    if size in _kivotos_font_cache:
        return _kivotos_font_cache[size]
    value = ImageFont.truetype(io.BytesIO(_kivotos_font_bytes), size)
    try: value.set_variation_by_axes([400])
    except Exception: pass
    if len(_kivotos_font_cache) >= 3:
        _kivotos_font_cache.pop(next(iter(_kivotos_font_cache)))
    _kivotos_font_cache[size] = value
    return value
`;
  self.postMessage({progress:'executing'});await py.runPythonAsync(prelude+String(event.data.code));self.postMessage({progress:'collecting'});
  const files=[];let total=0;
  for(const name of py.FS.readdir('/output')){
   if(!/^[\w\u3400-\u9fff ()-]{1,100}\.(png|jpg|jpeg|txt|csv|json|docx|xlsx|pptx|pdf)$/.test(name))continue;
   const file='/output/'+name,stat=py.FS.lstat(file);
   if(!py.FS.isFile(stat.mode)||stat.size<1||stat.size>512*1024)continue;
   total+=stat.size;if(files.length>=3||total>512*1024)throw Error('output-limit');
   const data=py.FS.readFile(file);let binary='';
   for(let i=0;i<data.length;i+=32768)binary+=String.fromCharCode(...data.subarray(i,i+32768));
   files.push({name,data:btoa(binary)});
  }
  self.postMessage({ok:files.length>0,files,log:logs.slice(0,2000),error:files.length?'':'no-output-files'});
 }catch(error){self.postMessage({ok:false,files:[],error:String(error?.message||'program-error').slice(-1200),log:logs.slice(0,2000)});}
};
