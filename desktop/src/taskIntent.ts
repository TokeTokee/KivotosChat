import {readingQuestion,type DeliveryKind} from './fileDelivery.ts';
export type TaskFormat=DeliveryKind|'workshop';
const allFormats:readonly string[]=['docx','xlsx','pptx','md','txt','csv','html','json','workshop'];
export function localTask(text:string):TaskFormat|undefined{
  const t=text.trim();
  if(readingQuestion(t))return;
  if(/^\/(?:混合流程|制作|文件助手|工作流|批量制作)(?:\s|$)/.test(t))return 'workshop';
  if(!/(?:导出|生成|制作|创建|做成|写成|整理成|转成|存成|汇总成|整理为|做一|转为|保存为|打包|帮我做)/i.test(t))return;
  if(/Excel|XLSX|工作簿|电子表格/i.test(t))return 'xlsx';
  if(/PowerPoint|PPT|幻灯片|演示文稿/i.test(t))return 'pptx';
  if(/\bHTML\b|网页/i.test(t))return 'html';
  if(/\bJSON\b/i.test(t))return 'json';
  if(/\bCSV\b/i.test(t))return 'csv';
  if(/Markdown|\.md\b/i.test(t))return 'md';
  if(/\.txt\b|纯文本|记事本|文本文件/i.test(t))return 'txt';
  if(/Word|DOCX|文档|报告|简历/i.test(t))return 'docx';
  if(/文件|图表|脚本|工作流|压缩包/i.test(t))return 'workshop';
}
export function parseTaskIntent(raw:string):TaskFormat|undefined{
  const label=raw.trim().toLowerCase();
  return allFormats.includes(label)?label as TaskFormat:undefined;
}
