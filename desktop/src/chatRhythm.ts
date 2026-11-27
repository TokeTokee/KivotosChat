import type { Role } from './model.ts';
export function segmentCount(roll = Math.random()) {
    return roll < .44 ? 1 : roll < .79 ? 2 : roll < .92 ? 3 : roll < .98 ? 4 : 5;
}
export function typingDelay(text: string) {
    return Math.min(7000, 760 + Array.from(text).length * 72);
}
export function splitChat(text: string, requested: number): string[] {
    if (requested <= 1)
        return text.trim() ? [text.trim()] : [];
    const lines = text.trim().split(/(?:\r?\n)+/).map(line => line.trim()).filter(Boolean);
    const units = lines.length >= requested ? lines : lines.flatMap(line => line.match(/[^。！？!?]+[。！？!?]*[”’」』]?|[。！？!?]+/gu) ?? [line]);
    const remaining = [...units];
    const out: string[] = [];
    for (let n = Math.min(requested, units.length); n > 0; n--)
        out.push(remaining.splice(0, Math.ceil(remaining.length / n)).join(lines.length >= requested ? '\n' : ''));
    return out;
}
export function mentionedMembers(text: string, members: Role[]) {
    const names = [...members].sort((a, b) => b.name.length - a.name.length);
    const ids = new Set<string>();
    for (const tail of text.split(/[@＠]/u).slice(1)) {
        const member = names.find(row => tail.startsWith(row.name));
        if (member)
            ids.add(member.id);
    }
    return members.filter(member => ids.has(member.id));
}
export function groupLines(text: string, speakers: string[]) {
    const out: {
        speaker: string;
        text: string;
    }[] = [];
    for (const raw of text.trim().split(/\r?\n/)) {
        const line = raw.trim();
        if (!line)
            continue;
        const who = speakers.find(name => line.startsWith(name + '：') || line.startsWith(name + ':'));
        if (who)
            out.push({ speaker: who, text: line.slice(who.length + 1).trim() });
        else if (!out.length && speakers.length === 1 && !/^[^。！？：:\n]{1,40}[:：]/.test(line))
            out.push({ speaker: speakers[0]!, text: line });
        else if (out.length && !/^[^。！？：:\n]{1,40}[:：]/.test(line))
            out[out.length - 1]!.text += '\n' + line;
        else
            throw new Error('群聊回复的发言人不在本轮名单中，请重试。');
    }
    if (!out.length || out.some(m => !m.text) || out.length > 12)
        throw new Error('群聊返回格式无效，请重试。');
    return out;
}
