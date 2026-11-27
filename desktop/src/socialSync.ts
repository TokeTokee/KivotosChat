import { isId, type Workspace } from './model.ts';

export const socialKinds = ['chapter', 'post', 'comment', 'like'];
type Value = Record<string, unknown>;
type Row = { key: string; value: Value };

export function socialRows(work: Workspace): Row[] {
  const worlds = new Set(work.worlds.map(w => w.id));
  const rows: Row[] = (work.chapters ?? []).filter(c => worlds.has(c.world)).map(c => ({
    key: ['chapter', c.world, c.id].join('/'), value: { id: c.id, title: c.title, note: c.note, updated: c.updated, refs: c.refs },
  }));
  for (const post of work.posts.filter(p => worlds.has(p.world))) {
    const path = [post.world, post.author, post.id].join('/');
    rows.push({ key: 'post/' + path, value: { id: post.id, text: post.text, time: post.at, saved:!!post.saved,
      randomLimit: post.randomLimit ?? 0, welcomeTarget: post.welcomeTarget ?? 0, welcomeMinutes:post.welcomeMinutes ?? 0 } });
    if (post.liked) rows.push({ key: 'like/' + path + '/local-user', value: { id: 'local-user', name: '' } });
    for (const [id, name] of Object.entries(post.roleLikes ?? {})) {
      if (isId(id)) rows.push({ key: 'like/' + path + '/' + id, value: { id, name } });
    }
    for (const c of post.comments) rows.push({ key: 'comment/' + path + '/' + c.id, value: {
      id: c.id, author: c.author ?? 'local-user', name: c.name, text: c.text, time: c.at, replyTo: c.replyTo ?? '', direct: c.direct === true,
      replyAt: c.replyAt ?? 0, replyActor: c.replyActor ?? '',
    } });
  }
  return rows;
}

export function applySocial(work: Workspace, key: string, value: Value | null, parentDeleted = false): boolean {
  const [kind, world, owner, postId, child] = key.split('/');
  if (!world || !owner || !work.worlds.some(w => w.id === world)) return false;
  const str = (v: unknown, n: number) => typeof v === 'string' && v.length <= n;
  const timestamp = (v: unknown) => typeof v === 'number' && Number.isSafeInteger(v) && v >= 0;
  if (kind === 'chapter') {
    if (postId || (value && (value.id !== owner || !str(value.title,80) || !String(value.title).trim() || !str(value.note,2000) ||
        !timestamp(value.updated) || !Array.isArray(value.refs) || value.refs.length < 1 || value.refs.length > 200 ||
        !value.refs.every(r => typeof r === 'string' && r.split('/').length === 2 && r.split('/').every(isId))))) return false;
    work.chapters = (work.chapters ?? []).filter(c => c.world !== world || c.id !== owner);
    if (value) work.chapters.push({ id: owner, world, title: String(value.title), note: String(value.note),
      updated: Number(value.updated), refs: [...new Set(value.refs as string[])] });
    return true;
  }
  if (!postId || (value && !parentDeleted && owner !== 'local-user' && !work.conversations.some(r => r.id === owner && r.world === world))) return false;
  const post = work.posts.find(p => p.world === world && p.author === owner && p.id === postId);
  if (kind === 'post') {
    if (child || (value && (value.id !== postId || !str(value.text,4000) || !timestamp(value.time)))) return false;
    if (!value) work.posts = work.posts.filter(p => p !== post);
    else {
      const entry = post ?? { id: postId, world, author: owner, liked: false, comments: [], at: 0, text: '' };
      Object.assign(entry, { text: value.text, at: value.time, ...(typeof value.saved==='boolean'?{saved:value.saved}:{}), randomLimit: Number(value.randomLimit) || undefined,
        welcomeTarget: Number(value.welcomeTarget) || undefined, welcomeMinutes: Number(value.welcomeMinutes) || undefined });
      if (!post) work.posts.push(entry);
    }
    return true;
  }
  if (!child || (value && value.id !== child)) return false;
  if (kind === 'like') {
    if (value && !str(value.name,100)) return false;
    if (!post) return !value || parentDeleted;
    if (child === 'local-user') post.liked = !!value;
    else {
      post.roleLikes ??= {};
      if (value) post.roleLikes = { ...post.roleLikes, [child]: String(value.name) };
      else delete post.roleLikes[child];
    }
    return true;
  }
  if (kind !== 'comment') return false;
  if (value && (!isId(value.author) || !str(value.text,1000) || !str(value.name,100) || !timestamp(value.time) ||
      (value.replyTo && !isId(value.replyTo)))) return false;
  if (!post) return !value || parentDeleted;
  const existing = post.comments.find(c => c.id === child);
  if (!value) post.comments = post.comments.filter(c => c.id !== child);
  else {
    const c = { id: child, text: String(value.text), name: String(value.name), at: Number(value.time),
      author: String(value.author), replyTo: value.replyTo ? String(value.replyTo) : undefined, direct: value.direct === true,
      replyActor: isId(value.replyActor) ? value.replyActor : undefined, replyAt: timestamp(value.replyAt) && value.replyAt ? Number(value.replyAt) : undefined };
    if (existing) Object.assign(existing,c);
    else post.comments.push(c);
    post.comments.sort((a,b) => a.at - b.at || a.id.localeCompare(b.id,'en'));
  }
  return true;
}
