import { modeLabel, type Chapter, type Message, type Role, type Workspace } from './model.ts';

export type ChapterLine = { key: string; role: Role; message: Message; author: string };
export function chapterLines(work: Workspace): ChapterLine[] {
  const lines: ChapterLine[] = [];
  for (const role of work.conversations) {
    if (role.world !== work.selectedWorld) continue;
    for (const message of role.messages) {
      if (message.revoked || message.failed || !message.text.trim()) continue;
      lines.push({ key: role.id + '/' + message.id, role, message,
        author: message.mine ? work.profile.name || '我' : message.speaker || role.name });
    }
  }
  return lines.sort((a, b) => a.message.at - b.message.at);
}

export function chapterMarkdown(chapter: Chapter, worldName: string, lines: ChapterLine[]): string {
  const keys = new Set(chapter.refs);
  const entries = lines.filter(line => keys.has(line.key) && line.role.world === chapter.world);
  const paragraphs = ['# ' + chapter.title, '世界线 · ' + worldName];
  if (chapter.note.trim()) paragraphs.push(chapter.note.trim());
  for (const {role, message, author} of entries) {
    paragraphs.push('## ' + new Date(message.at).toLocaleString() + ' · ' + role.name + ' · ' + modeLabel[message.mode],
      author + '\n\n' + message.text.split(/\r?\n/).map(line => '> ' + line).join('\n'));
  }
  const missing = keys.size - entries.length;
  if (missing) paragraphs.push('有 ' + missing + ' 条原文已不可用。');
  return paragraphs.join('\n\n') + '\n';
}
