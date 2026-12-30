import { ownerId, ownerIn } from './identity.ts';
import { initialData } from './network.ts';
import { pageHead, readWatch } from './normalize.ts';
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

/** Only actual Watch later rows count. Suggestions on the same page and gaps in an incomplete list prove nothing. */
export async function watchLaterNow(id: string, entry: string): Promise<boolean> {
  const data = await read('/playlist?list=WL');
  if (!data || pageHead(data)?.id !== 'WL') return false;
  const lists = all(data.contents, 'playlistVideoListRenderer');
  if (lists.length !== 1 || !Array.isArray(lists[0]?.contents)) return false;
  const list = lists[0];
  const rows = list.contents.map((one: Json) => one.playlistVideoRenderer);
  if (!entry) return rows.some((row: Json) => row?.videoId === id && row.setVideoId);
  return !list.continuations?.length && list.isEditable === true &&
    rows.every((row: Json) => row?.setVideoId && row.setVideoId !== entry && row.videoId !== id);
}
