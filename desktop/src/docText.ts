import { isObject } from './model.ts';

export type LocalDocument = { name: string; kind: string; text: string; size: number; encoding: string };

export function tableRows(text: string, separator: string, maximumRows = 80, maximumColumns = 24): string[][] {
  const rows: string[][] = [];
  let row: string[] = [];
  let value = '';
  let quoted = false;
  for (let i = 0; i < text.length && rows.length < maximumRows; i++) {
    const char = text[i];
    if (char === '"' && (quoted || value === '')) {
      if (quoted && text[i + 1] === '"') { value += '"'; i++; }
      else quoted = !quoted;
    } else if (char === separator && !quoted) {
      row.push(value); value = '';
    } else if ((char === '\n' || char === '\r') && !quoted) {
      if (char === '\r' && text[i + 1] === '\n') i++;
      row.push(value); rows.push(row); row = []; value = '';
    } else value += char;
  }
  if (rows.length < maximumRows && (value || row.length)) rows.push([...row, value]);
  return rows.map(record => record.slice(0, maximumColumns));
}

export function readCharacterCard(input: string) {
  const root: unknown = JSON.parse(input);
  if (!isObject(root)) throw new Error('角色卡不是 JSON 对象。');
  if (root.spec && !['chara_card_v2', 'chara_card_v3'].includes(String(root.spec))) throw new Error('角色卡版本暂不支持。');
  const card = isObject(root.data) ? root.data : root;
  const size = (key: string, limit: number) => typeof card[key] === 'string' ? card[key].trim().slice(0, limit) : '';
  const name = size('name', 80);
  if (!name) throw new Error('角色卡缺少名称。');
  return { name, bio: isObject(card.extensions) && typeof card.extensions.signature==='string' ? card.extensions.signature.trim().slice(0,1200) : '', cardNotes:size('creator_notes',16000), sourceCardJson:input, greeting: size('first_mes', 1000),
    persona: [size('description', 10000), size('personality', 4000), size('scenario', 4000), size('mes_example', 4000)]
      .filter(Boolean).join('\n\n').slice(0, 16000) };
}
