import { account, GUEST, signedOut } from './identity.ts';
import type { Answer } from './network.ts';
import { comment, readPage, type Row } from './normalize.ts';
import { accept, containsRow, holds, reject, replies } from './store.ts';
import { endsOf, markOf, only, source, type Json } from './values.ts';

interface Thread { key: string; path: string; post: string; run: string; parent: string; owner: string; since: number }
const waiting = new Map<string, Thread>();
const loaded = (thread: Thread) => account() === thread.owner && containsRow(thread.path, thread.run, thread.parent) &&
  containsRow(thread.path, thread.run, thread.post);
const here = (thread: Thread) => location.pathname + location.search === thread.path && loaded(thread);
const commentId = (id: unknown): id is string => typeof id === 'string' && /^[\w.-]{1,256}$/.test(id);
const child = (thread: Thread, row: Row | null): row is Row => !!row && row.kind === 'comment' &&
  commentId(row.key) && !containsRow(thread.path, thread.run, row.key);

/** A post's replies arrive on the browse page. Never append them to its top-level comments. */
export function tookPostReplies(answer: Answer) {
  if (answer.kind !== 'browse' && answer.kind !== 'next') return false;
  const body = answer.body;
  const actions = [body?.onResponseReceivedActions, body?.onResponseReceivedEndpoints, body?.onResponseReceivedCommands]
    .filter(Array.isArray).flat().map(action => action?.appendContinuationItemsAction ?? action?.reloadContinuationItemsCommand)
    .filter(part => typeof part?.targetId === 'string' && part.targetId.startsWith('comment-replies-item-'));
  if (!actions.length) return false;
  for (const thread of waiting.values()) {
    if (answer.path !== thread.path || answer.sentAt < thread.since || !here(thread)) continue;
    const parts = actions.filter(part => part.targetId === 'comment-replies-item-' + thread.parent);
    if (parts.length !== 1 || !Array.isArray(parts[0].continuationItems)) continue;
    waiting.delete(thread.key);
    if (answer.status !== 200 || signedOut(body) !== (thread.owner === GUEST)) {
      reject(thread.key, answer.status === 429 ? 'limit' : 'failed');
      continue;
    }
    const items = parts[0].continuationItems;
    const page = readPage({ contents: items }, thread.path);
    const rows = page.rows.filter(row => child(thread, row));
    if (rows.length) accept(thread.key, rows, page.more, holds(thread.key), endsOf(items));
    else reject(thread.key, 'changed');
  }
  return true;
}

/** Match the parent's own renderer by ID. A byline or its position cannot identify a thread. */
function replyBox(parent: string) {
  const matches = [...document.querySelectorAll('ytm-comment-thread-renderer')].filter(row => {
    const ids = [source(row)?.comment?.commentRenderer?.commentId, source(row.querySelector('ytm-comment-renderer'))?.commentId].filter(Boolean);
    return ids.length > 0 && ids.every(id => id === parent);
  });
  if (matches.length !== 1) return null;
  const boxes = matches[0]!.querySelectorAll('ytm-comment-replies-renderer');
  return boxes.length === 1 ? boxes[0]! : null;
}

function showMore(box: Element) {
  const label = /^(?:(?:show|view) )?(?:1 reply|(?:[\d,.]+[KMB]? )?(?:more )?replies)$/i;
  return only([...box.querySelectorAll<HTMLElement>('button')].filter(button => {
    if (box.contains(button.closest('ytm-comment-renderer')) || button.closest(':disabled, [aria-disabled=true], [inert]')) return false;
    const continuation = button.closest('ytm-continuation-item-renderer');
    return !!markOf(source(continuation)) || [button.textContent, button.getAttribute('aria-label')].some(value => label.test(value?.trim() ?? ''));
  }));
}

function displayed(thread: Thread, box: Element) {
  return [...box.querySelectorAll('ytm-comment-renderer')].map(item => comment(source(item)))
    .filter((row): row is Row => child(thread, row));
}

export async function postReplies(key: string, path: string, { parent, run, owner }: Json, go: (path: string) => void) {
  const post = /^\/post\/([\w-]{1,256})(?:\?[^#]*)?$/.exec(path)?.[1];
  if (!post || !commentId(parent) || post === parent ||
      !run || !owner || key !== `postReplies:${run}:${parent}`) return reject(key, 'changed');
  const thread = { key, path, post, run, parent, owner, since: 0 };
  if (!loaded(thread)) return reject(key, 'changed');
  // The first rows can come from a separate page read while the browser still shows Home.
  go(path);
  let box = replyBox(parent);
  for (let turn = 0; turn < 16 && !box && here(thread); turn++) {
    await new Promise(done => setTimeout(done, 150));
    box = replyBox(parent);
  }
  if (!box || !here(thread)) return reject(key, 'changed');
  const more = showMore(box);
  if (!holds(key)) {
    const rows = displayed(thread, box);
    if (rows.length) return accept(key, rows, !!more, false);
  }
  if (!more) return reject(key, 'changed');
  const before = replies(key);
  thread.since = Date.now();
  waiting.set(key, thread);
  try {
    more.click();
    for (let turn = 0; turn < 80 && waiting.get(key) === thread && here(thread); turn++) {
      // An expanded, cached thread may not need a network request.
      if (!holds(key) && (turn === 3 || turn === 12) && replyBox(parent) === box) {
        const rows = displayed(thread, box);
        if (rows.length) return accept(key, rows, !!showMore(box), false);
      }
      await new Promise(done => setTimeout(done, 100));
    }
    if (replies(key) === before) reject(key, 'failed');
  } finally { waiting.delete(key); }
}
