import {Unzip,UnzipInflate} from 'fflate';

export function unpackBounded(data:Uint8Array, fileLimit:number, totalLimit:number, countLimit:number,
  include:(path:string)=>boolean):Record<string,Uint8Array> {
  // Non-ZIP64 packs have a single central directory terminated by the EOCD record.
  const view=new DataView(data.buffer,data.byteOffset,data.byteLength);
  let end=data.length-22;
  const first=Math.max(0,end-65535);
  while(end>=first && !(view.getUint32(end,true)===0x06054b50 &&
    end+22+view.getUint16(end+20,true)===data.length))end--;
  if(end<first || view.getUint16(end+4,true)!==0 || view.getUint16(end+6,true)!==0 ||
    view.getUint32(end+16,true)+view.getUint32(end+12,true)!==end)throw Error('压缩包目录不完整');
  const files:Record<string,Uint8Array>=Object.create(null);
  const names=new Set<string>();
  const rawLimit=Math.max(countLimit*4,2400);
  let total=0,pending=0,included=0,seen=0;
  const archive=new Unzip(entry=>{
    if(names.has(entry.name)||++seen>rawLimit)throw Error('压缩包条目重复或数量超限');
    names.add(entry.name);
    if(entry.name.endsWith('/')||!include(entry.name))return;
    if(++included>countLimit)throw Error('压缩包条目重复或数量超限');
    if(entry.originalSize!==undefined&&entry.originalSize>fileLimit)throw Error('压缩包文件过大');
    let size=0;
    const chunks:Uint8Array[]=[];
    pending++;
    entry.ondata=(err,chunk,final)=>{
      if(err)throw err;
      size+=chunk.length;total+=chunk.length;
      if(size>fileLimit||total>totalLimit)throw Error('解压内容超过容量限制');
      if(chunk.length)chunks.push(chunk);
      if(final){
        if(entry.originalSize!==undefined&&size!==entry.originalSize)throw Error('压缩包文件长度不符');
        const value=new Uint8Array(size);
        let offset=0;
        for(const bytes of chunks){value.set(bytes,offset);offset+=bytes.length;}
        files[entry.name]=value;
        pending--;
      }
    };
    entry.start();
  });
  archive.register(UnzipInflate);
  for(let i=0;i<data.length;i+=4096)archive.push(data.subarray(i,i+4096),i+4096>=data.length);
  if(pending)throw Error('压缩包不完整');
  return files;
}
