import { ownerId, ownerIn } from './identity.ts';
import { initialData } from './network.ts';
import { pageHead, readPage, readWatch } from './normalize.ts';
import { all, type Json } from './values.ts';

/** Reads a page of YouTube once more, for what it says now. Null when it does not come or is another account's. */
async function read(path: string, field?: 'ytInitialPlayerResponse'): Promise<Json> {
  const owner = ownerId();
  if (!owner) return null;
  const reply = await fetch(path, { credentials: 'same-origin', cache: 'no-store' });
  if (!reply.ok) return null;
  const html = await reply.text();
  return ownerIn(html) === owner && ownerId() === owner ? initialData(html, field) : null;
}

export function playerResponseNow(id: string): Promise<Json> {
  return read(`/watch?v=${id}`, 'ytInitialPlayerResponse');
}

/** What YouTube says about one video, and about this account and it. */
export async function videoNow(id: string): Promise<Json> {
  const data = await read(`/watch?v=${id}`);
  return data?.currentVideoEndpoint?.watchEndpoint?.videoId === id ? readWatch(data)?.about ?? null : null;
}

/** What the header of a channel or a playlist says. */
export async function headNow(path: string): Promise<Json> {
  const data = await read(path);
  return data ? pageHead(data) : null;
}

/** System lists such as Liked videos have separate controls. */
export const editableList = (id: unknown): id is string => typeof id === 'string' && /^(?:WL|PL[\w-]{1,78})$/.test(id);

interface Membership { selected?: boolean; entry?: string; removed?: boolean; editable?: boolean; privacy?: string; count?: string }

/** Suggestions, a shorter first page or a missing row cannot prove a removal. Two copies can have different entry IDs. */
export function membership(data: Json, list: string, video: string, entry = ''): Membership {
  const head = data && pageHead(data);
  if (!editableList(list) || head?.kind !== 'playlist' || head.id !== list) return {};
  const lists = all(data.contents, 'playlistVideoListRenderer');
  if (lists.length !== 1 || !Array.isArray(lists[0]?.contents)) return {};
  const body = lists[0];
  if (body.playlistId != null && body.playlistId !== list) return {};
  const rows: Json[] = body.contents.map((item: Json) => item?.playlistVideoRenderer);
  const matches = rows.filter(row => row?.videoId === video && typeof row.setVideoId === 'string' && row.setVideoId);
  const editable = body.isEditable === true && !all(data.header, 'playlistHeaderRenderer').some(item => item?.isEditable === false);
  const complete = editable && !body.continuations?.length && !all(body, 'continuationItemRenderer').length &&
    rows.every(row => typeof row?.setVideoId === 'string' && row.setVideoId && typeof row.videoId === 'string') &&
    new Set(rows.map(row => row.setVideoId)).size === rows.length;
  const selected = matches.length ? true : complete ? false : undefined;
  return {
    selected, editable, privacy: head.privacy, count: head.count,
    entry: complete && matches.length === 1 ? matches[0].setVideoId : undefined,
    removed: !!entry && complete && rows.every(row => row.setVideoId !== entry),
  };
}

export async function membershipNow(list: string, video: string, entry = '') {
  if (!editableList(list)) return {};
  return membership(await read('/playlist?list=' + list), list, video, entry);
}

export async function playlistChanged(list: string, video: string, entry: string): Promise<boolean> {
  const result = await membershipNow(list, video, entry);
  return entry ? result.removed === true : result.selected === true;
}

/** Only names and summary text cross into the sheet. Inspect a custom playlist only if the viewer chooses it. */
export async function savedLists() {
  const data = await read('/feed/playlists');
  if (!data) return null;
  const page = readPage(data, '/feed/playlists');
  const seen = new Set(['WL']);
  const items: { id: string; title: string; count: string }[] = [];
  for (const row of page.rows) {
    const entries: Json[] = row.kind === 'strip' ? row.data.items : [{ ...row.data, kind: row.kind }];
    for (const item of entries) {
      if (item.kind !== 'playlist' || !editableList(item.id) || seen.has(item.id) || typeof item.title !== 'string' || !item.title.trim()) continue;
      items.push({ id: item.id, title: item.title.slice(0, 160), count: String(item.count ?? '').slice(0, 60) });
      seen.add(item.id);
      if (items.length >= 40) return { items, more: true };
    }
  }
  return { items, more: page.more };
}
