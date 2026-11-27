import {addWordSection,editChart,markRecalculation,writeCell} from './officeXml';
import {recalculateSheets} from './officeFormula';

export type OfficeSource={kind:'docx'|'pptx'|'xlsx';name:string;parts:Record<string,string>;token:string};
export type OfficeEdit={op:string;find:string;value:string;part:string;align:string;cell:string;series:number;support:boolean;spacing:number;pageBreak:boolean;point:number;legend:string;labels:boolean;recalc:boolean};
export const officeDefaults:OfficeEdit={op:'replace',find:'',value:'',part:'',align:'center',cell:'A1',series:1,support:false,spacing:8,pageBreak:false,point:1,legend:'r',labels:true,recalc:false};
export const operations:Record<string,string>={replace:'跨格式替换正文',align:'段落对齐',append:'追加段落',section:'插入章节',cell:'修改单元格',formula:'写入 Excel 公式',recalc:'重算公式',chartTitle:'图表标题',chartColor:'系列颜色',chartValue:'修改图表数据点',chartLegend:'图例位置',chartLabels:'数值标签'};
export function officeSheets(s:OfficeSource|undefined){
  if(!s?.parts['xl/workbook.xml']||!s.parts['xl/_rels/workbook.xml.rels'])return [];
  const links=els(parse(s.parts['xl/_rels/workbook.xml.rels']),'Relationship');
  return els(parse(s.parts['xl/workbook.xml']),'sheet').flatMap(sheet=>{
    const id=sheet.getAttributeNS('http://schemas.openxmlformats.org/officeDocument/2006/relationships','id');
    const target=links.find(l=>l.getAttribute('Id')===id)?.getAttribute('Target');
    const path=target?.startsWith('/')?target.slice(1):'xl/'+target;
    return s.parts[path]?[{key:path,name:sheet.getAttribute('name')??path}]:[];
  });
}
const w='http://schemas.openxmlformats.org/wordprocessingml/2006/main',a='http://schemas.openxmlformats.org/drawingml/2006/main';
function parse(xml:string){const doc=new DOMParser().parseFromString(xml,'application/xml');if(doc.getElementsByTagName('parsererror').length)throw new Error('文档 XML 损坏。');return doc;}
function els(root:Document|Element,tag:string){return Array.from(root.getElementsByTagNameNS('*',tag));}
function child(node:Element,ns:string,tag:string,first=false){const local=tag.substring(tag.lastIndexOf(':')+1);let element=Array.from(node.children).find(e=>e.localName===local&&e.namespaceURI===ns);
  if(!element){element=node.ownerDocument.createElementNS(ns,tag);node.insertBefore(element,first?node.firstChild:null);}return element;}
function replaceRuns(runs:Element[],needle:string,replacement:string){
  const texts=runs.map(el=>el.textContent??'');let total=0;
  const start=texts.map(s=>{const n=total;total+=s.length;return n;});
  const full=texts.join('');const positions:number[]=[];
  for(let i=full.indexOf(needle);i>=0;i=full.indexOf(needle,i+needle.length)) positions.push(i);
  for(const pos of positions.reverse()){
    const end=pos+needle.length;const left=start.findIndex((n,i)=>n+texts[i]!.length>pos);
    let right=left;while(start[right]!+texts[right]!.length<end)right++;
    const suffix=runs[right]!.textContent!.slice(end-start[right]!);
    runs[left]!.textContent=runs[left]!.textContent!.slice(0,pos-start[left]!)+replacement+(left===right?suffix:'');
    runs[left]!.setAttributeNS('http://www.w3.org/XML/1998/namespace','xml:space','preserve');
    if(left!==right){for(let j=left+1;j<right;j++)runs[j]!.textContent='';runs[right]!.textContent=suffix;}
  } return positions.length;
}
export function applyOfficeEdit(s:OfficeSource,options:Partial<OfficeEdit>){
    const edit={...officeDefaults,...options};
    if(!Object.prototype.hasOwnProperty.call(operations,edit.op)||typeof edit.value!=='string'||typeof edit.find!=='string'||edit.value.length>20000||edit.find.length>1000)throw Error('Office 编辑参数无效');
    const sheets=officeSheets(s),charts=Object.keys(s.parts).filter(k=>k.includes('/charts/'));
    const named=sheets.find(sh=>sh.name===edit.part);
    if(named)edit.part=named.key;
    if(edit.part && (edit.op.startsWith('chart')?!charts.includes(edit.part):['cell','formula'].includes(edit.op)&&!sheets.some(sh=>sh.key===edit.part)))throw Error('指定的图表或工作表不存在');
    const output:Record<string,string>={};let changes=0;
    function changeSheet(sheet:string,address:string,text:string,formula=false){
      const raw=s!.parts[sheet],book=s!.parts['xl/workbook.xml'];if(!raw||!book)throw Error('没有找到图表数据所在工作表。');
      const doc=parse(raw),workbook=parse(book);writeCell(doc,address,text,formula);markRecalculation(workbook);
      output[sheet]=new XMLSerializer().serializeToString(doc);output['xl/workbook.xml']=new XMLSerializer().serializeToString(workbook);
    }
    const chartOp=edit.op.startsWith('chart');
    const selectedPart=chartOp?(charts.includes(edit.part)?edit.part:charts[0]):(sheets.find(x=>x.key===edit.part)?.key||sheets[0]?.key);
    for(const [name,raw] of Object.entries(s.parts)){
      const auxiliary=edit.support&&edit.op==='replace'&&(/^(?:word\/(?:header\d+|footer\d+|footnotes|endnotes)|ppt\/(?:notesSlides\/notesSlide|slideMasters\/slideMaster|slideLayouts\/slideLayout)\d+)\.xml$/.test(name)||charts.includes(name));
      const text=name==='word/document.xml'||/^ppt\/slides\/slide\d+\.xml$/.test(name)||name==='xl/sharedStrings.xml'||/^xl\/worksheets\/sheet\d+\.xml$/.test(name)||auxiliary;
      if(!text && name!==selectedPart)continue;
      const doc=parse(raw);let count=0;
      if((edit.op==='replace'||edit.op==='align')&&text){
        if(!edit.find)throw new Error('请输入查找文字。');
        const tag=s.kind==='xlsx'&&!charts.includes(name)?(name.includes('sharedStrings')?'si':'is'):'p';
        for(const para of els(doc,tag)){const runs=els(para,'t').filter(t=>{
          for(let ancestor=t.parentElement;ancestor&&ancestor!==para;ancestor=ancestor.parentElement)if(ancestor.localName===tag)return false;
          return true;
        });if(!runs.map(el=>el.textContent).join('').includes(edit.find))continue;
          if(edit.op==='replace')count+=replaceRuns(runs,edit.find,edit.value);
          else{const ns=s.kind==='docx'?w:a;const pp=child(para,ns,s.kind==='docx'?'w:pPr':'a:pPr',true);
            if(s.kind==='docx')child(pp,w,'w:jc').setAttributeNS(w,'w:val',edit.align);else pp.setAttribute('algn',({center:'ctr',left:'l',right:'r'} as Record<string,string>)[edit.align]!);count++;}
        }
      }else if(edit.op==='section'&&name==='word/document.xml'){
        addWordSection(doc,edit.find,edit.value,edit.spacing,edit.pageBreak);count++;
      }else if(edit.op==='append'&&name==='word/document.xml'){
        if(!edit.value.trim())throw new Error('请输入新段落。');
        const body=els(doc,'body')[0]!;const section=Array.from(body.children).find(n=>n.localName==='sectPr')??null;
        for(const line of edit.value.split(/\r?\n/)){const p=doc.createElementNS(w,'w:p');child(child(p,w,'w:r'),w,'w:t').textContent=line;body.insertBefore(p,section);count++;}
      }else if(['cell','formula'].includes(edit.op)&&name===selectedPart){
        const address=edit.cell.trim().toUpperCase();
        changeSheet(name,address,edit.value,edit.op==='formula');changes++;continue;
      }else if(chartOp&&name===selectedPart){
        const link=editChart(doc,{op:edit.op,value:edit.value,series:edit.series,point:edit.point,legend:edit.legend,show:edit.labels,isExcel:s.kind==='xlsx'});
        if(link)changeSheet(sheets.find(s=>s.name===link.sheet)?.key??'',link.address,edit.value);count++;
      }
      if(count){changes+=count;output[name]=new XMLSerializer().serializeToString(doc);}
    }
    let calcNote='';
    if(s.kind==='xlsx'&&(edit.op==='recalc'||edit.recalc)){
      const result=recalculateSheets(sheets.map(sh=>({path:sh.key,name:sh.name,xml:parse(output[sh.key]??s.parts[sh.key]!)})));
      Object.assign(output,result.parts);changes+=result.computed;
      calcNote=' 已计算 '+result.computed+' 个公式，另有 '+result.skipped+' 个需由 Excel 重算。';
    }
    if(!changes)throw new Error('没有匹配到可修改的内容。'+calcNote);
    return {output,changes,calcNote};
}
