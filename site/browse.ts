import type { Control } from '@moksha/page';
import { ORIGIN, ownerId, ownerIn, signedOut, GUEST } from './identity.ts';
import { direct, initialData, type Answer } from './network.ts';
import { readAbout, readPage, unavailableChannel, type Page } from './normalize.ts';
import { accept, holds, info, reject, replies } from './store.ts';
import { listIn, source, type Json } from './values.ts';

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

function publish(key: string, page: Page) {
  const { head, chips, tabs, searchFilters } = page;
  const query = new URL(key, ORIGIN).searchParams.get('search_query');
  const options = query ? searchFilters.filter(one => new URL(one.path, ORIGIN).searchParams.get('search_query') === query) : [];
  facts.set(key, { head, chips, tabs, searchFilters: options });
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

/** Lists that YouTube calls too old, and those it is reading again. */
const old = new Set<string>(), renewed = new Set<string>();

async function load(key: string, path: string) {
  const owner = ownerId();
  if (!owner) return reject(key, 'account');
  const renew = here() === path && old.has(key) && document.querySelector<HTMLElement>('ytm-background-promo-renderer button');
  if (renew) {
    // The website has to read it again itself, or it would have no next rows for the new ones.
    const before = replies(key);
    old.delete(key);
    renewed.add(key);
    renew.click();
    for (let turn = 0; turn < 120 && replies(key) <= before; turn++) await wait(100);
    if (renewed.delete(key)) reject(key, 'failed');
    return;
  }
  let reply: Response;
  try { reply = await fetch(path, { credentials: 'same-origin' }); }
  catch { return reject(key, 'failed'); }
  if (!reply.ok) {
    if (ownerId() !== owner) return reject(key, 'account');
    const missing = !reply.redirected && unavailableChannel(path, reply.status);
    if (missing) return publish(key, missing);
    return reject(key, reply.status === 429 ? 'limit' : 'failed');
  }
  const html = await reply.text();
  // The website may have changed account while this was on its way.
  if (ownerIn(html) !== owner || ownerId() !== owner) return reject(key, 'account');
  const data = initialData(html);
  if (!data) return reject(key, 'changed');
  publish(key, unavailableChannel(path, reply.status, data) ?? readPage(data, key));
}

/** Lets the website ask for its next rows itself, by reaching the end of its own list. */
async function more(key: string, path: string) {
  // The page has let go of what it knew about this list, and next rows alone would lose the first ones.
  if (!holds(key)) return load(key, path);
  const before = replies(key);
  name(path, key);
  const moved = here() !== path;
  go(path);
  // After a move the website reads the page first.
  const until = Date.now() + (moved ? 20_000 : 12_000);
  if (moved) await wait(500);
  // The website forgets a filter when it leaves the page.
  const filter = moved && filters.get(key);
  if (filter) return chip(key, path, { text: filter });
  while (Date.now() < until) {
    if (replies(key) > before) return;
    const end = document.scrollingElement ?? document.documentElement;
    if (document.querySelector('ytm-continuation-item-renderer, .spinner')) {
      end.scrollTop = Math.max(0, end.scrollHeight - innerHeight * 2.5);
      await wait(60);
      end.scrollTop = end.scrollHeight;
    }
    for (let turn = 0; turn < 12 && replies(key) <= before; turn++) await wait(100);
  }
  reject(key, 'failed');
}

/** Home and the other pages draw their filters in two ways. */
const chipIn = (text: string) => [...document.querySelectorAll<HTMLElement>('chip-shape button, ytm-chip-cloud-chip-renderer .chip-container')].find(one => one.textContent?.trim() === text);

/** Presses one of the website's own filters. */
async function chip(key: string, path: string, { text }: Json) {
  const before = replies(key);
  name(path, key);
  go(path);
  const until = Date.now() + 12_000;
  while (!chipIn(text) && Date.now() < until) await wait(100);
  const found = chipIn(text);
  if (!found) return reject(key, 'failed');
  replaced.add(key);
  found.click();
  while (replies(key) <= before && Date.now() < until) await wait(100);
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
  const { key, since } = names.get(answer.path) ?? { key: '', since: 0 };
  // The first rows of a list came with [load]. The website reads them again when it moves there.
  if (answer.kind === 'page' || !key || !holds(key) || answer.path !== here()) return;
  if (answer.sentAt < since || answer.sentAt < (begun.get(key) ?? 0)) return;
  if (answer.status !== 200 || !answer.body) return reject(key, answer.status === 429 ? 'limit' : 'failed');
  if (signedOut(answer.body) !== (ownerId() === GUEST)) return;
  const reloaded = [...answer.body.onResponseReceivedActions ?? [], ...answer.body.onResponseReceivedEndpoints ?? []].some((action: Json) => action.reloadContinuationItemsCommand);
  const page = readPage(answer.body, key);
  if (answer.body.contents && renewed.delete(key)) return publish(key, page);
  if (page.rows.some(row => row.data.again)) old.add(key);
  // The comments of a post follow the post, though the website puts them in the place of its spinner.
  if (reloaded && key.startsWith('/post/')) return accept(key, page.rows, page.more, true);
  if (reloaded || answer.body.onResponseReceivedActions || answer.body.onResponseReceivedCommands || answer.body.onResponseReceivedEndpoints || answer.body.continuationContents) accept(key, page.rows, page.more, !replaced.delete(key) && !reloaded);
}

const HEADER = 'yt-page-header-view-model, page-header-view-model, ytm-c4-tabbed-header-renderer';
const headers = () => [...document.querySelectorAll<HTMLElement>(HEADER)].filter(one => one.getClientRects().length > 0);
export const titleOf = (path: string) => String(facts.get(path)?.head?.title ?? '');

/** The button to follow this channel, in the header of its own page. The last channel's page can be there for a moment after the address has changed. */
export function membership(path: string, channel: string) {
  if (here() !== path) return null;
  const found = headers().flatMap(one => [...one.querySelectorAll('yt-subscribe-button-view-model')]).filter(one => source(one)?.channelId === channel);
  const buttons = found.length === 1 ? [...found[0]!.querySelectorAll<HTMLElement>('button')].filter(one => one.getClientRects().length > 0) : [];
  return buttons.length === 1 ? buttons[0]! : null;
}

/** Whether that button says that the account follows the channel. Null while it does not say either. */
export function followed(path: string, channel: string): boolean | null {
  const button = membership(path, channel);
  const label = button?.getAttribute('aria-label') || (button?.textContent ?? '').trim();
  return /^subscribe\b/i.test(label) ? false : /^(unsubscribe|subscribed)\b/i.test(label) ? true : null;
}

/** The button that keeps the open playlist in the person's library. Its own header has to lead to the videos of that list. */
export const keeping = (path: string, list = listIn(path)) => {
  if (here() !== path || !list || listIn(path) !== list) return null;
  const found = headers().filter(one => [...one.querySelectorAll('a[href*="list="]')].some(link => listIn(link.getAttribute('href')!) === list));
  return found.length !== 1 ? null : [...found[0]!.querySelectorAll<HTMLElement>('button[aria-pressed]')].find(one => /^save playlist|^remove from library/i.test(one.getAttribute('aria-label') ?? '')) ?? null;
};

/** What people search for that begins with the typed text, as YouTube says. */
export function suggested({ status, body }: Answer) {
  if (status !== 200 || !Array.isArray(body?.[1])) return;
  // A channel can stand among them, with its name, handle, picture and id under the site's own short names.
  const known = body[1].map((one: Json) => one?.[3]).find((one: Json) => /^UC[\w-]{22}$/.test(one?.zav) && one.zao);
  const channel = known && { name: String(known.zao), path: `/channel/${known.zav}`, handle: /^@/.test(known.zaf) ? String(known.zaf) : '', image: /^https:\/\/yt3\./.test(known.zai) ? String(known.zai) : '' };
  info('suggest', { text: String(body[0]), channel, items: body[1].map((one: Json) => String(one?.[0] ?? '')).filter(Boolean).slice(0, 12) });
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
  chip: once(chip),
  /** Home is already in the document the website started with, so it needs no request. */
  first: ({ key }: { key: string }) => {
    const data = (window as Json).ytInitialData;
    if (here() !== '/' || !ownerId() || !data?.contents) return { started: false };
    name('/', key);
    publish(key, readPage(data, key));
    return { started: true };
  },
  /** Types into the website's own search field, which then asks for suggestions itself. */
  suggest: ({ text }: { text: string }) => {
    const field = document.querySelector<HTMLInputElement>('input[name=search_query]');
    if (!field) return { started: false };
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(field, String(text).slice(0, 200));
    field.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'insertText' }));
    return { started: true };
  },
  about: ({ channel, token }: { channel: string; token: string }) => {
    if (!/^UC[\w-]{22}$/.test(channel) || typeof token !== 'string' || !token || token.length > 4000) return { started: false };
    void describe(channel, token).catch(() => info(`about:${channel}`, { failed: true }));
    return { started: true };
  },
  /** Goes to a channel or a playlist, and says whether its button to follow or keep it is there yet. */
  meet: ({ path, channel }: { path: string; channel?: string }) => { if (allowed(path)) go(path); return { ready: !!(channel ? membership(path, channel) : keeping(path)) }; },
  go: ({ path }: { path: string }) => { if (allowed(path)) go(path); return { at: here() }; },
} satisfies Record<string, Control>;
