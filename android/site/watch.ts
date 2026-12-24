import type { Control } from '@moksha/page';
import { GUEST, ownerId, signedOut } from './identity.ts';
import type { Answer } from './network.ts';
import { readPage, readWatch, type Row } from './normalize.ts';
import { current, isPlayer } from './player.ts';
import { accept, holds, info, reject, replies } from './store.ts';
import { find, text, trim, type Json } from './values.ts';

const wait = (ms: number) => new Promise(done => setTimeout(done, ms));

/** The comments of the open video in the website's own order, to find one of them on its page. */
let threads: { video: string; rows: Row[] } = { video: '', rows: [] };

/** The first data of a video's page: what it says about the video, and what to watch after it. */
function opened(id: string, data: Json) {
  const read = readWatch(data);
  if (!read) return;
  info(`watch:${id}`, { id, ...read.about, list: read.list });
  accept(`related:${id}`, read.related.rows, read.related.more, false);
}

const named = (path: string) => new URL(path, location.origin).searchParams.get('v') ?? /^\/shorts\/([\w-]{11})/.exec(path)?.[1] ?? null;

let begun = false;
/** The video a document started with. Its data is written in the document, so the website never asks for it. Says whether there is nothing left to wait for. */
export function begin(): boolean {
  if (begun || !isPlayer()) return true;
  const id = current();
  const data = (window as Json).ytInitialData;
  if (!data?.contents) return begun = !id && document.readyState === 'complete';
  begun = true;
  const about = data.currentVideoEndpoint?.watchEndpoint?.videoId;
  if (id && (!about || about === id) && signedOut(data) === (ownerId() === GUEST)) opened(id, data);
  return true;
}

/** An answer the page that plays got from YouTube. */
export function watched(answer: Answer) {
  if (!isPlayer() || !answer.body || signedOut(answer.body) !== (ownerId() === GUEST)) return;
  const id = named(answer.path);
  if (!id) return;
  if (answer.kind === 'page') return opened(id, answer.body);
  if (answer.kind !== 'next') return;
  if (answer.body.contents?.singleColumnWatchNextResults) return opened(id, answer.body);
  for (const action of [...answer.body.onResponseReceivedEndpoints ?? [], ...answer.body.onResponseReceivedActions ?? []]) added(id, action);
}

/** YouTube names the part of the page that new rows belong to. */
function added(id: string, action: Json) {
  const first = action.reloadContinuationItemsCommand;
  const part = first ?? action.appendContinuationItemsAction;
  if (!part) return;
  const target = String(part.targetId ?? '');
  const items: Json[] = part.continuationItems ?? [];
  const head = items.map(item => item.commentsHeaderRenderer).find(Boolean);
  if (head) info(`comments:${id}`, trim({
    count: text(head.countText) || text(head.commentsCount), mine: find(head.createRenderer, 'authorThumbnail') ? true : undefined,
    channel: !JSON.stringify(head.createRenderer ?? '').includes('channelCreationFormEndpoint'),
    sorts: (find(head.sortMenu, 'subMenuItems') ?? []).map((one: Json) => ({ title: text(one.title), on: one.selected === true })),
  }));
  const page = readPage({ onResponseReceivedActions: [{ appendContinuationItemsAction: { continuationItems: items } }] });
  const parent = /^comment-replies-item-(.+)$/.exec(target)?.[1];
  if (parent) return accept(`replies:${parent}`, page.rows, page.more, holds(`replies:${parent}`) && !first);
  if (/comment/.test(target) || page.rows.some(row => row.kind === 'comment')) {
    const fresh = !!first || threads.video !== id;
    if (head && !page.rows.length && !page.more) return;
    if (fresh) threads = { video: id, rows: [] };
    threads.rows.push(...page.rows.filter(row => row.kind === 'comment'));
    return accept(`comments:${id}`, page.rows, page.more, !fresh);
  }
  if (page.rows.length || page.more) accept(`related:${id}`, page.rows, page.more, true);
}

const deck = () => [...document.querySelectorAll('ytm-comment-thread-renderer')];

/** The comment's place on the page, but only when it still is the same comment. */
export function threadOf(commentId: string): Element | null {
  const at = threads.rows.findIndex(row => row.key === commentId);
  if (at < 0) return null;
  const by = String(threads.rows[at]!.data.by ?? '');
  const holdsIt = (element: Element | undefined) => !!element && [...element.querySelectorAll('button[aria-label]')].some(button => button.getAttribute('aria-label')!.startsWith(`${by}.`));
  const all = deck();
  return holdsIt(all[at]) ? all[at]! : null;
}

const buttonIn = (root: ParentNode | null, label: RegExp) => [...root?.querySelectorAll<HTMLElement>('button') ?? []].find(button => label.test(`${button.getAttribute('aria-label') ?? ''}`) || label.test(button.innerText ?? ''));

/** Presses until the website asked for more, and says so when it did not. */
async function until(key: string, press: () => boolean, ms = 12_000) {
  const before = replies(key);
  const end = Date.now() + ms;
  while (Date.now() < end) {
    if (replies(key) > before) return;
    const pressed = press();
    for (let turn = 0; turn < (pressed ? 25 : 2) && replies(key) <= before; turn++) await wait(100);
  }
  if (replies(key) <= before) reject(key, 'failed');
}

const reach = (element: Element | null | undefined) => {
  element?.scrollIntoView({ block: 'end' });
  return !!element;
};

const busy = new Set<string>();
const once = (key: string, work: () => Promise<void>) => {
  if (busy.has(key)) return { started: false };
  busy.add(key);
  void work().catch(() => reject(key, 'failed')).finally(() => busy.delete(key));
  return { started: true };
};

export const watchControls = {
  /** Opens the website's comments, which it loads only then. */
  comments: ({ id }: { id: string }) => {
    if (id !== current()) return { started: false };
    const key = `comments:${id}`;
    if (holds(key) && threads.video === id) return { started: true };
    return once(key, () => until(key, () => {
      const entry = document.querySelector<HTMLElement>('comments-entry-point-teaser-view-model, comments-entry-point-header-renderer, ytm-comments-entry-point-header-renderer')
        ?? buttonIn(document, /^View [\d.,KMB]* ?comments?$/i);
      const open = entry?.closest<HTMLElement>('button') ?? entry?.querySelector<HTMLElement>('button') ?? entry;
      open?.click();
      return !!open;
    }));
  },
  moreComments: ({ id }: { id: string }) => {
    if (id !== current()) return { started: false };
    const key = `comments:${id}`;
    return once(key, () => until(key, () => reach([...document.querySelectorAll('ytm-continuation-item-renderer')].filter(one => !one.closest('ytm-comment-replies-renderer') && one.closest('[class*=engagement-panel]')).at(-1))));
  },
  replies: ({ id }: { id: string }) => {
    const key = `replies:${id}`;
    return once(key, () => until(key, () => {
      const thread = threadOf(id);
      const button = buttonIn(thread, /repl(y|ies)$/i);
      reach(button);
      button?.click();
      return !!button;
    }));
  },
  moreRelated: ({ id }: { id: string }) => {
    if (id !== current()) return { started: false };
    const key = `related:${id}`;
    return once(key, () => until(key, () => reach([...document.querySelectorAll('ytm-continuation-item-renderer')].filter(one => !one.closest('[class*=engagement-panel]')).at(-1))));
  },
} satisfies Record<string, Control>;
