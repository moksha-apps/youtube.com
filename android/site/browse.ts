import type { Control } from '@moksha/page';
import { ORIGIN, ownerId, ownerIn, signedOut, GUEST } from './identity.ts';
import { initialData, type Answer } from './network.ts';
import { readPage, type Page } from './normalize.ts';
import { accept, holds, info, reject, replies } from './store.ts';
import type { Json } from './values.ts';

const wait = (ms: number) => new Promise(done => setTimeout(done, ms));
export const here = () => location.pathname + location.search;

/** Which list each address of the website fills. */
const names = new Map<string, string>();
/** What each page said about itself, and the filter that is in use on it. */
const facts = new Map<string, Json>();
const filters = new Map<string, string>();
/** Lists whose next answer takes the place of what they hold. */
const replaced = new Set<string>();

/** The rows the website itself has drawn on its last pages, in their order. Its page does not say which place of a list a row is. */
const drawn = new Map<string, { id: string; entry: string }[]>();
const placed = (page: Page) => page.rows.map(row => ({ id: String(row.data.id ?? ''), entry: String(row.data.entry ?? '') }));
function draw(path: string, page: Page, append: boolean) {
  const rows = append ? [...drawn.get(path) ?? [], ...placed(page)] : placed(page);
  drawn.delete(path);
  drawn.set(path, rows);
  if (drawn.size > 6) drawn.delete(drawn.keys().next().value!);
}
/** Whether this place is the only one of the video on the website's own page. */
export const alone = (path: string, id: string, entry: string) => {
  const same = drawn.get(path)?.filter(row => row.id === id) ?? [];
  return same.length === 1 && !!entry && same[0]!.entry === entry;
};

function publish(key: string, page: Page) {
  const { head, chips, tabs } = page;
  facts.set(key, { head, chips, tabs });
  filters.delete(key);
  replaced.delete(key);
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
  if (!reply.ok) return reject(key, reply.status === 429 ? 'limit' : 'failed');
  const html = await reply.text();
  // The website may have changed account while this was on its way.
  if (ownerIn(html) !== owner || ownerId() !== owner) return reject(key, 'account');
  const data = initialData(html);
  if (!data) return reject(key, 'changed');
  publish(key, readPage(data));
}

/** Lets the website ask for its next rows itself, by reaching the end of its own list. */
async function more(key: string, path: string) {
  // The page has let go of what it knew about this list, and next rows alone would lose the first ones.
  if (!holds(key)) return load(key, path);
  const before = replies(key);
  names.set(path, key);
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
  names.set(path, key);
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
  if (answer.kind === 'page' && answer.status === 200 && /^\/playlist\?/.test(answer.path)) draw(answer.path, readPage(answer.body), false);
  const key = names.get(answer.path);
  if (answer.kind === 'browse' && !key && drawn.has(answer.path) && answer.body) draw(answer.path, readPage(answer.body), true);
  // The first rows of a list came with [load]. The website reads them again when it moves there.
  if (answer.kind === 'page' || !key || !holds(key) || answer.path !== here()) return;
  if (answer.status !== 200 || !answer.body) return reject(key, answer.status === 429 ? 'limit' : 'failed');
  if (signedOut(answer.body) !== (ownerId() === GUEST)) return;
  const reloaded = [...answer.body.onResponseReceivedActions ?? [], ...answer.body.onResponseReceivedEndpoints ?? []].some((action: Json) => action.reloadContinuationItemsCommand);
  const page = readPage(answer.body);
  if (answer.kind === 'browse' && drawn.has(answer.path)) draw(answer.path, page, !reloaded && !answer.body.contents);
  if (answer.body.contents && renewed.delete(key)) return publish(key, page);
  if (page.rows.some(row => row.data.again)) old.add(key);
  if (reloaded || answer.body.onResponseReceivedActions || answer.body.onResponseReceivedCommands || answer.body.onResponseReceivedEndpoints || answer.body.continuationContents) accept(key, page.rows, page.more, !replaced.delete(key) && !reloaded);
}

const HEADER = 'yt-page-header-view-model, page-header-view-model, ytm-c4-tabbed-header-renderer';
const headers = () => [...document.querySelectorAll<HTMLElement>(HEADER)].filter(one => one.getClientRects().length > 0);
export const titleOf = (path: string) => String(facts.get(path)?.head?.title ?? '');

/**
 * The header of this channel's own page. A list on that page can hold buttons of other channels, and the last channel's
 * page can be there for a moment after the address has changed. The header therefore has to show the exact handle.
 */
export function headOf(path: string, channel?: string): HTMLElement | null {
  if (here() !== path) return null;
  const head = facts.get(path)?.head;
  if (channel && head?.id && head.id !== channel) return null;
  const inPath = /^\/(@[^/?]+)/.exec(path)?.[1];
  const handle = (inPath ? decodeURIComponent(inPath) : String(head?.handle ?? '')).toLowerCase();
  if (!handle) return null;
  const found = headers().filter(one => [...one.querySelectorAll('*')].some(leaf => !leaf.children.length && leaf.textContent?.trim().toLowerCase() === handle));
  return found.length === 1 ? found[0]! : null;
}
export const membership = (path: string, channel?: string) => [...headOf(path, channel)?.querySelectorAll<HTMLElement>('button') ?? []]
  .find(one => /^(un)?subscribed?\b/i.test(one.getAttribute('aria-label') || (one.textContent ?? '').trim())) ?? null;

const listIn = (address: string) => { try { return new URL(address, location.origin).searchParams.get('list'); } catch { return null; } };
/** The button that keeps the open playlist in the person's library. Its own header has to lead to the videos of that list. */
export const keeping = (path: string, list = listIn(path)) => {
  if (here() !== path || !list || listIn(path) !== list) return null;
  const found = headers().filter(one => [...one.querySelectorAll('a[href*="list="]')].some(link => listIn(link.getAttribute('href')!) === list));
  return found.length !== 1 ? null : [...found[0]!.querySelectorAll<HTMLElement>('button[aria-pressed]')].find(one => /^save playlist|^remove from library/i.test(one.getAttribute('aria-label') ?? '')) ?? null;
};

/** What people search for that begins with the typed text, as YouTube says. */
export function suggested({ status, body }: Answer) {
  if (status !== 200 || !Array.isArray(body?.[1])) return;
  info('suggest', { text: String(body[0]), items: body[1].map((one: Json) => String(one?.[0] ?? '')).filter(Boolean).slice(0, 12) });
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
    names.set('/', key);
    publish(key, readPage(data));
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
  /** Goes to a channel or a playlist, and says whether its button to follow or keep it is there yet. */
  meet: ({ path }: { path: string }) => { if (allowed(path)) go(path); return { ready: here() === path && !!(membership(path) ?? keeping(path)) }; },
  go: ({ path }: { path: string }) => { if (allowed(path)) go(path); return { at: here() }; },
} satisfies Record<string, Control>;
