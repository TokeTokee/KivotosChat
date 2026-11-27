export type ReportBlock={type:'heading'|'text';text:string}|{type:'table';rows:string[][]};
const separator=/^:?-{3,}:?$/;
function row(line:string){return line.trim().replace(/^\||\|$/g,'').split(/(?<!\\)\|/).map(s=>s.trim().replace(/\\\|/g,'|'));}
export function reportBlocks(text:string):ReportBlock[]{
  if(!text.trim()||text.length>150000)throw Error('每份导出正文须为 1–150,000 字符。');
  const lines=text.replace(/\r\n?/g,'\n').split('\n'), blocks:ReportBlock[]=[];
  for(let i=0;i<lines.length;i++){
    const line=lines[i]!.trimEnd();
    if(!line.trim())continue;
    const header=row(line), delim=i+1<lines.length?row(lines[i+1]!):[];
    if(line.includes('|')&&header.length>=2&&delim.length===header.length&&delim.every(cell=>separator.test(cell))){
      const rows=[header];i++;
      while(i+1<lines.length&&lines[i+1]!.includes('|')){
        const cells=row(lines[i+1]!);if(cells.length!==header.length)break;
        rows.push(cells);i++;
      }
      blocks.push({type:'table',rows});
    }else if(/^#{1,6}\s/.test(line))blocks.push({type:'heading',text:line.replace(/^#{1,6}\s+/,'')});
    else blocks.push({type:'text',text:line});
  }return blocks;
}
export async function wordReport(title:string,body:string):Promise<string>{
  const {Document,Packer,Paragraph,TextRun,Table,TableRow,TableCell,WidthType,HeadingLevel}=await import('docx');
  const children:(InstanceType<typeof Paragraph>|InstanceType<typeof Table>)[]=[new Paragraph({text:title,heading:HeadingLevel.TITLE})];
  for(const block of reportBlocks(body)){
    if(block.type==='table'){
      children.push(new Table({width:{size:100,type:WidthType.PERCENTAGE},rows:block.rows.map((r,i)=>new TableRow({tableHeader:i===0,children:r.map(cell=>
        new TableCell({shading:i===0?{fill:'24538B'}:undefined,children:[new Paragraph({children:[new TextRun({text:cell,bold:i===0,color:i===0?'FFFFFF':'1F2B3B'})]})]}))}))}));
      children.push(new Paragraph(''));
    }else children.push(new Paragraph({text:block.text,heading:block.type==='heading'?HeadingLevel.HEADING_1:undefined,spacing:{after:120}}));
  }
  return Packer.toBase64String(new Document({creator:'KivotosChat',title,styles:{default:{document:{run:{font:'Microsoft YaHei',size:22}}}},sections:[{children}]}));
}
export async function slideReport(title:string,body:string,chart:boolean):Promise<string>{
  const {default:Pptx}=await import('pptxgenjs');const ppt=new Pptx();ppt.layout='LAYOUT_WIDE';ppt.author='KivotosChat';ppt.title=title;
  ppt.theme={headFontFace:'Microsoft YaHei',bodyFontFace:'Microsoft YaHei'};
  let page=0,heading=title,buffer:string[]=[];
  function slide(){
    if(++page>120)throw Error('分页后超过 120 页，请缩短所选正文。');
    const s=ppt.addSlide();s.background={color:'F4F7FB'};
    s.addText(heading,{x:0.65,y:0.48,w:12.0,h:0.78,fontSize:27,bold:true,color:'193D6B',fit:'shrink',margin:0});
    s.addText(String(page),{x:11.9,y:6.99,w:0.75,h:0.24,fontSize:10,color:'577696',align:'right',margin:0});return s;
  }
  function flush(){if(buffer.length){slide().addText(buffer.join('\n'),{x:0.7,y:1.55,w:11.9,h:5.15,fontSize:22,color:'233144',margin:0,fit:'shrink',breakLine:false,paraSpaceAfter:9});buffer=[];}}
  for(const block of reportBlocks(body)){
    if(block.type==='heading'){flush();if(heading!==title&&page===0)slide();heading=block.text;continue;}
    if(block.type==='table'){
      flush();const [header,...rows]=block.rows;
      if(!header||header.length>15||rows.length>1500)throw Error('演示表格最多 15 列、1,500 行，请选取摘要。');
      for(let i=0;i<Math.max(1,rows.length);i+=10){
        const data=[header,...rows.slice(i,i+10)].map((r,j)=>r.map(text=>({text,options:{bold:j===0,color:j===0?'FFFFFF':'243547',fill:{color:j===0?'24538B':j%2?'FFFFFF':'E9F1F8'}}})));
        slide().addTable(data,{x:.7,y:1.5,w:12,h:5.2,fontFace:'Microsoft YaHei',fontSize:15,border:{color:'C7D5E5',pt:0.65},margin:.055,autoPage:false});
      }
      if(chart&&header.length>=2&&rows.length>=2&&rows.length<=30&&rows.every(r=>r[0]&&r[1]?.trim()&&Number.isFinite(Number(r[1])))){
        slide().addChart(ppt.ChartType.bar,[{name:header[1]!,labels:rows.map(r=>r[0]!),values:rows.map(r=>Number(r[1]))}],{x:.7,y:1.5,w:12,h:5.1,barDir:'col',showLegend:false,chartColors:['3777B7']});
      }
      continue;
    }
    const chars=Array.from(block.text);
    for(let i=0;i<chars.length;i+=52){buffer.push(chars.slice(i,i+52).join(''));if(buffer.length>=8)flush();}
  }
  flush();if(page===0)slide();
  const output=await ppt.write({outputType:'base64',compression:true});if(typeof output!=='string')throw Error('演示文稿未能生成。');return output;
}
