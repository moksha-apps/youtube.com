import type { Control } from '@moksha/page';
import { ORIGIN, ownerId, ownerIn, signedOut, GUEST } from './identity.ts';
import { direct, expectingSuggestions, initialData, type Answer } from './network.ts';
import { readAbout, readPage, unavailableChannel, type Page } from './normalize.ts';
import { postReplies, tookPostReplies } from './postReplies.ts';
import { accept, holds, info, reject, replies } from './store.ts';
import { endsOf, only, type Json } from './values.ts';

const wait = (ms: number) => new Promise(done => setTimeout(done, ms));
export const here = () => location.pathname + location.search;

/** Which list each address of the website fills, and since when. An answer to a question from before that is not for it. */
const names = new Map<string, { key: string; since: number }>();
const name = (path: string, key: string) => { if (names.get(path)?.key !== key) names.set(path, { key, since: Date.now() }); };
/** When each list last began anew. Next rows that were asked for earlier follow the old ones. */
const begun = new Map<string, number>();
/** What each page said about itself, and the filter that is in use on it. */
const facts = new Map<string, Json>();
const filters = new Map<string, string>();
/** Lists whose next answer takes the place of what they hold. */
const replaced = new Set<string>();

// Some accounts are redirected to Home. Its videos cannot stand in for the inbox.
export const validInbox = (page: Page) => page.rows.every(row => ['head', 'notice', 'note'].includes(row.kind));

function publish(key: string, page: Page) {
  if (key === '/feed/notifications' && !validInbox(page)) return reject(key, 'changed');
  const { head, chips, tabs, searchFilters } = page;
  const query = new URL(key, ORIGIN).searchParams.get('search_query');
  const options = query ? searchFilters.filter(one => new URL(one.path, ORIGIN).searchParams.get('search_query') === query) : [];
  // When the website said this, so that an older answer never stands above it.
  const at = Date.now();
  facts.set(key, { at, head: head && { ...head, at }, chips, tabs, searchFilters: options });
  filters.delete(key);
  replaced.delete(key);
  begun.set(key, Date.now());
  info(`page:${key}`, facts.get(key));
  accept(key, page.rows, page.more, false);
}

/** Moves the website inside its own document, the way its own links do. Nothing is loaded again. */
export function go(path: string) {
  if (here() === path) return;
  history.pushState({}, '', path);
  dispatchEvent(new PopStateEvent('popstate', { state: history.state }));
}

export const allowed = (path: unknown): path is string => typeof path === 'string' && /^\/(?!\/)/.test(path) && new URL(path, ORIGIN).origin === ORIGIN;

/** Reads a list with a request of its own. No button of the website is pressed for that. */
async function load(key: string, path: string) {
  const owner = ownerId();
  if (!owner) return reject(key, 'account');
  let reply: Response;
  try { reply = await fetch(path, { credentials: 'same-origin', cache: path.startsWith('/playlist?list=') || path === '/feed/playlists' ? 'no-store' : 'default' }); }
  catch { return reject(key, 'failed'); }
  if (!reply.ok) {
    if (ownerId() !== owner) return reject(key, 'account');
    const missing = !reply.redirected && unavailableChannel(path, reply.status);
    if (missing) return publish(key, missing);
    return reject(key, reply.status === 429 ? 'limit' : 'failed');
  }
  if (path === '/feed/notifications' && reply.redirected && new URL(reply.url).pathname !== path) return reject(key, 'changed');
  const html = await reply.text();
  // The website may have changed account while this was on its way.
  if (ownerIn(html) !== owner || ownerId() !== owner) return reject(key, 'account');
  const data = initialData(html);
  if (!data) return reject(key, 'changed');
  publish(key, unavailableChannel(path, reply.status, data) ?? readPage(data, key));
}

/** Lets the website ask for its next rows itself, by reaching the end of its own list. */
async function more(key: string, path: string) {
  const owner = ownerId();
  if (!owner) return reject(key, 'account');
  // The page has let go of what it knew about this list, and next rows alone would lose the first ones.
  if (!holds(key)) return load(key, path);
  const before = replies(key);
  name(path, key);
  const moved = here() !== path;
  go(path);
  // After a move the website reads the page first.
  const until = Date.now() + (moved ? 20_000 : 12_000);
  if (moved) await wait(500);
  if (ownerId() !== owner) return reject(key, 'account');
  // The website forgets a filter when it leaves the page.
  const filter = moved && filters.get(key);
  if (filter) return chip(key, path, { text: filter });
  while (Date.now() < until) {
    if (replies(key) > before) return;
    if (ownerId() !== owner) return reject(key, 'account');
    // Another list has the page by now.
    if (here() !== path) break;
    const end = document.scrollingElement ?? document.documentElement;
    if (document.querySelector('ytm-continuation-item-renderer, .spinner')) {
      end.scrollTop = Math.max(0, end.scrollHeight - innerHeight * 2.5);
      await wait(60);
      if (here() !== path || ownerId() !== owner) continue;
      end.scrollTop = end.scrollHeight;
    }
    for (let turn = 0; turn < 12 && replies(key) <= before; turn++) await wait(100);
  }
  reject(key, 'failed');
}

/** Home and the other pages draw their filters in two ways, sometimes one inside the other. */
const chipsIn = (text: string) => only([...document.querySelectorAll<HTMLElement>('chip-shape button, ytm-chip-cloud-chip-renderer .chip-container')].filter(one => one.textContent?.trim() === text));

/** Presses one of the website's own filters. */
async function chip(key: string, path: string, { text }: Json) {
  const owner = ownerId();
  if (!owner) return reject(key, 'account');
  const before = replies(key);
  name(path, key);
  go(path);
  const until = Date.now() + 12_000;
  while (!chipsIn(text) && Date.now() < until && here() === path && ownerId() === owner) await wait(100);
  if (ownerId() !== owner) return reject(key, 'account');
  const found = chipsIn(text);
  // Only what this list itself named as a filter, on its own page, and only when one button can be meant.
  if (!found || here() !== path || !facts.get(key)?.chips?.some((one: Json) => one.text === text)) return reject(key, 'changed');
  replaced.add(key);
  found.click();
  while (replies(key) <= before && Date.now() < until) await wait(100);
  if (ownerId() !== owner) { replaced.delete(key); return reject(key, 'account'); }
  if (replies(key) <= before) { replaced.delete(key); return reject(key, 'failed'); }
  filters.set(key, text);
  const known = facts.get(key);
  if (known) {
    facts.set(key, { ...known, chips: known.chips.map((one: Json) => ({ ...one, on: one.text === text })) });
    info(`page:${key}`, facts.get(key));
  }
}

/** An answer to the page's own request for rows. */
export function took(answer: Answer) {
  if (answer.path.startsWith('/post/') && tookPostReplies(answer)) return;
  const { key, since } = names.get(answer.path) ?? { key: '', since: 0 };
  // The first rows of a list came with [load]. The website reads them again when it moves there.
  if (answer.kind === 'page' || !key || !holds(key) || answer.path !== here()) return;
  if (answer.sentAt < since || answer.sentAt < (begun.get(key) ?? 0)) return;
  if (answer.status !== 200 || !answer.body) return reject(key, answer.status === 429 ? 'limit' : 'failed');
  if (signedOut(answer.body) !== (ownerId() === GUEST)) return;
  const reloaded = [...answer.body.onResponseReceivedActions ?? [], ...answer.body.onResponseReceivedEndpoints ?? []].some((action: Json) => action.reloadContinuationItemsCommand);
  const page = readPage(answer.body, key);
  if (key === '/feed/notifications' && !validInbox(page)) return reject(key, 'changed');
  // The comments of a post follow the post, though the website puts them in the place of its spinner.
  if (reloaded && key.startsWith('/post/')) return accept(key, page.rows, page.more, true, endsOf(answer.body));
  if (reloaded || answer.body.onResponseReceivedActions || answer.body.onResponseReceivedCommands || answer.body.onResponseReceivedEndpoints || answer.body.continuationContents) accept(key, page.rows, page.more, !replaced.delete(key) && !reloaded, endsOf(answer.body));
}

/** The text that suggestions were asked for last. An answer for any other one comes too late. */
let wished = '';
let request = '';
const plain = (text: unknown) => String(text).trim().replace(/\s+/g, ' ').toLowerCase();

/** What people search for that begins with the typed text, as YouTube says. It names the text that it answers. */
export function suggested({ status, body, suggestion }: Answer) {
  if (!request || request !== suggestion || status !== 200 || !Array.isArray(body?.[1]) || !wished || plain(body[0]) !== plain(wished)) return;
  // A channel can stand among them, with its name, handle, picture and id under the site's own short names.
  const known = body[1].map((one: Json) => one?.[3]).find((one: Json) => /^UC[\w-]{22}$/.test(one?.zav) && one.zao);
  const channel = known && { name: String(known.zao), path: `/channel/${known.zav}`, handle: /^@/.test(known.zaf) ? String(known.zaf) : '', image: /^https:\/\/yt3\./.test(known.zai) ? String(known.zai) : '' };
  info('suggest', { text: wished, request, channel, items: body[1].map((one: Json) => String(one?.[0] ?? '')).filter(Boolean).slice(0, 12) });
}

/** Asks for the About panel of a channel with the question its page holds for that. */
async function describe(channel: string, token: string) {
  const owner = ownerId();
  const context = (window as Json).ytcfg?.get?.('INNERTUBE_CONTEXT');
  const reply = await direct('/youtubei/v1/browse?prettyPrint=false', { method: 'POST', credentials: 'same-origin', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ context, continuation: token }) });
  const said = reply.ok ? readAbout(await reply.json()) : null;
  if (ownerId() === owner) info(`about:${channel}`, said || { failed: true });
}

const running = new Set<string>();
/** The answer comes through the feeds, so that nothing private is returned by a control. */
const once = (work: (key: string, path: string, rest: Json) => Promise<void>): Control => ({ key, path, ...rest }: { key: string; path: string }) => {
  if (typeof key !== 'string' || !key || !allowed(path)) throw new Error('A list needs a name and an address');
  const name = `${work.name} ${key}`;
  if (running.has(name)) return { started: false };
  running.add(name);
  void work(key, path, rest).catch(() => reject(key, 'failed')).finally(() => running.delete(name));
  return { started: true };
};

export const lists = {
  load: once(load),
  more: once(more),
  morePostReplies: once((key, path, args) => postReplies(key, path, args, go)),
  chip: once(chip),
  /** Home is already in the document the website started with, so it needs no request. */
  first: ({ key }: { key: string }) => {
    const data = (window as Json).ytInitialData;
    if (here() !== '/' || !ownerId() || !data?.contents) return { started: false };
    name('/', key);
    publish(key, readPage(data, key));
    return { started: true };
  },
  /** Types into the website's own search field, which then asks for suggestions itself. It has no size until YouTube's search is open, and nothing is pressed here, so it need not be in sight. A longer text than 200 characters gets no suggestions, because an answer for its beginning would be one for another text. */
  suggest: ({ text, request: next }: { text: string; request: string }) => {
    request = '';
    if (typeof text !== 'string' || !text || text.length > 200 || typeof next !== 'string' || !next) return { started: false };
    const [field, ...others] = document.querySelectorAll<HTMLInputElement>('input[name=search_query]');
    if (!field || others.length) return { started: false };
    wished = text;
    request = next;
    expectingSuggestions(request);
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(field, text);
    field.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'insertText' }));
    return { started: true };
  },
  about: ({ channel, token }: { channel: string; token: string }) => {
    if (!/^UC[\w-]{22}$/.test(channel) || typeof token !== 'string' || !token || token.length > 4000) return { started: false };
    void describe(channel, token).catch(() => info(`about:${channel}`, { failed: true }));
    return { started: true };
  },
  go: ({ path }: { path: string }) => { if (allowed(path)) go(path); return { at: here() }; },
} satisfies Record<string, Control>;
