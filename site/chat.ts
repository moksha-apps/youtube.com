import type { Control } from '@moksha/page';
import { picture, target, text, trim, type Json } from './values.ts';

/**
 * The live chat, to read only. YouTube's chat page runs out of sight and the app draws the messages, so nothing of
 * the page is ever on the screen. It runs in a browser profile of its own where nobody is signed in, so it can only
 * hold what everybody may read.
 */
const PATH = '/live_chat';
/** The app marks the page that is only read. The same page without it is YouTube's own, with everything in it. */
const MARK = 'moksha=chat';
const KEPT = 400;
const PART = 80;
const WORDS = 1200;
/** Bytes of all entries together, of one whole answer, and of one entry. A few long messages weigh more than many short ones. */
const KEPT_SIZE = 300_000;
const PART_SIZE = 48_000;
const ENTRY_SIZE = 12_000;
const LINK = 1000;
const ID = 200;
/** How many deleted messages one entry names. */
const GONE = 50;
const encoder = new TextEncoder();
const bytes = (value: unknown) => encoder.encode(JSON.stringify(value)).length;
const isId = (id: unknown): id is string => typeof id === 'string' && id.length > 0 && id.length <= ID;

interface Row {
  id: string; kind: 'text' | 'paid' | 'member' | 'notice'; name?: string; photo?: string; role?: string; verified?: boolean;
  text?: string; links?: [number, number, string][]; amount?: string; color?: number; at?: number;
}
interface Entry { n: number; size: number; row?: Row; on?: string; gone?: string[] }

const state = {
  doc: '', address: '', known: false, size: 0, /** The last entry that made room for newer ones. */ dropped: 0, note: '', /** YouTube named no next answer. That alone does not say why. */ stopped: false, count: 0, heard: 0, failed: false,
  view: '', views: {} as Record<string, string>, entries: [] as Entry[], authors: new Map<string, string>(),
};

/** What someone wrote, with its links. YouTube gives an emoji as a picture, so its own sign or its name stands for it. */
export function words(message: Json): { text: string; links?: [number, number, string][] } {
  if (!Array.isArray(message?.runs)) return { text: text(message).slice(0, WORDS) };
  let whole = '';
  const links: [number, number, string][] = [];
  for (const run of message.runs) {
    const emoji = run?.emoji;
    const part = String(emoji ? emoji.isCustomEmoji ? emoji.shortcuts?.[0] ?? '' : emoji.emojiId ?? '' : run?.text ?? '');
    const to = target(run?.navigationEndpoint);
    if (to && to.length <= LINK && part && whole.length + part.length <= WORDS) links.push([whole.length, part.length, to]);
    whole += part;
  }
  return links.length ? { text: whole.slice(0, WORDS), links: links.slice(0, 20) } : { text: whole.slice(0, WORDS) };
}

const short = (url: string | undefined) => url && url.length <= LINK ? url : undefined;

/** One message as the app draws it, or null for what it does not show. Menus and buttons of a message are not read. */
export function row(item: Json): Row | null {
  const [name, it] = Object.entries<Json>(item ?? {})[0] ?? [];
  if (!isId(it?.id)) return null;
  const by = (from: Json) => {
    const badges: string[] = (from.authorBadges ?? []).map((one: Json) => one?.liveChatAuthorBadgeRenderer).flatMap((badge: Json) => badge?.icon?.iconType ?? (badge?.customThumbnail ? 'MEMBER' : []));
    return {
      name: text(from.authorName).slice(0, 100), photo: short(picture(from.authorPhoto, 64)), verified: badges.includes('VERIFIED'),
      role: ['OWNER', 'MODERATOR', 'MEMBER'].find(role => badges.includes(role))?.toLowerCase(),
    };
  };
  const base = { id: String(it.id), at: Math.floor(Number(it.timestampUsec ?? 0) / 1000) || undefined };
  switch (name) {
    case 'liveChatTextMessageRenderer': return trim<Row>({ ...base, kind: 'text', ...by(it), ...words(it.message) });
    case 'liveChatPaidMessageRenderer':
      return trim<Row>({ ...base, kind: 'paid', ...by(it), ...words(it.message), amount: text(it.purchaseAmountText).slice(0, 40), color: it.bodyBackgroundColor });
    case 'liveChatPaidStickerRenderer':
      return trim<Row>({ ...base, kind: 'paid', ...by(it), text: String(it.sticker?.accessibility?.accessibilityData?.label ?? 'Sticker').slice(0, 200),
        amount: text(it.purchaseAmountText).slice(0, 40), color: it.moneyChipBackgroundColor });
    case 'liveChatMembershipItemRenderer': {
      const said = words(it.message);
      return trim<Row>({ ...base, kind: 'member', ...by(it), ...(said.text ? said : {}), amount: [text(it.headerPrimaryText), text(it.headerSubtext)].filter(Boolean).join(' · ').slice(0, 200) });
    }
    case 'liveChatSponsorshipsGiftPurchaseAnnouncementRenderer': {
      const head = it.header?.liveChatSponsorshipsHeaderRenderer;
      return head ? trim<Row>({ ...base, kind: 'member', ...by(head), amount: text(head.primaryText).slice(0, 200) }) : null;
    }
    case 'liveChatSponsorshipsGiftRedemptionAnnouncementRenderer': return trim<Row>({ ...base, kind: 'text', ...by(it), ...words(it.message) });
    case 'liveChatViewerEngagementMessageRenderer': return trim<Row>({ ...base, kind: 'notice', ...words(it.message) });
    case 'liveChatModeChangeMessageRenderer': return trim<Row>({ ...base, kind: 'notice', text: [text(it.text), text(it.subtext)].filter(Boolean).join(' ').slice(0, 300) });
    default: return null;
  }
}

/** False when it is too large for one entry. */
function put(entry: Omit<Entry, 'n' | 'size'>): boolean {
  // With its number and the comma after it, as it stands in the answer.
  const weigh = () => bytes({ n: state.count + 1, ...entry }) + 1;
  let size = weigh();
  if (size > ENTRY_SIZE && entry.row?.links) { const { links: _, ...row } = entry.row; entry = { ...entry, row }; size = weigh(); }
  if (size > ENTRY_SIZE) return false;
  state.entries.push({ n: ++state.count, size, ...entry });
  state.size += size;
  while (state.entries.length > 1 && (state.entries.length > KEPT || state.size > KEPT_SIZE)) {
    const oldest = state.entries.shift()!;
    state.size -= oldest.size;
    state.dropped = oldest.n;
  }
  return true;
}

function forget(all: unknown[]) {
  const named = new Set(all.filter(isId));
  // Someone who has not heard of the replacement yet still shows what it replaced.
  for (const { row, on } of state.entries) if (row && on && named.has(row.id)) named.add(on);
  const ids = [...named];
  if (!ids.length) return;
  for (const id of ids) state.authors.delete(id);
  state.entries = state.entries.filter(entry => !entry.row || !ids.includes(entry.row.id));
  state.size = state.entries.reduce((sum, entry) => sum + entry.size, 0);
  // One name always fits, so halves of a part that is too large do in the end.
  const say = (gone: string[]) => { if (!put({ gone }) && gone.length > 1) { const half = gone.length >> 1; say(gone.slice(0, half)); say(gone.slice(half)); } };
  for (let at = 0; at < ids.length; at += GONE) say(ids.slice(at, at + GONE));
}

function add(item: Json, on?: string) {
  const next = row(item);
  if (!next) return;
  const author = Object.values<Json>(item)[0]?.authorExternalChannelId;
  // What the replaced one had replaced itself is named once more, because its own entry goes away now.
  const before = on ? state.entries.filter(entry => entry.row?.id === on).flatMap(entry => entry.on ?? []) : [];
  // What it was to replace goes away even when the new one is too large.
  if (!put(on ? { row: next, on } : { row: next })) { if (on) forget([on]); return; }
  if (on && on !== next.id) {
    // The old one must not come back for someone who reads everything from the start.
    state.entries = state.entries.filter(entry => entry.row?.id !== on);
    state.size = state.entries.reduce((sum, entry) => sum + entry.size, 0);
    state.authors.delete(on);
    if (before.length) forget(before);
  }
  if (isId(author)) state.authors.set(next.id, author);
  if (state.authors.size > KEPT) {
    const kept = new Set(state.entries.map(entry => entry.row?.id));
    for (const id of state.authors.keys()) { if (state.authors.size <= KEPT) break; if (!kept.has(id)) state.authors.delete(id); }
  }
}

function follow(actions: Json) {
  for (const action of Array.isArray(actions) ? actions : []) {
    if (action?.addChatItemAction) add(action.addChatItemAction.item);
    else if (action?.replaceChatItemAction) {
      const { targetItemId, replacementItem } = action.replaceChatItemAction;
      if (row(replacementItem)) add(replacementItem, isId(targetItemId) ? targetItemId : undefined); else if (targetItemId) forget([targetItemId]);
    } else if (action?.markChatItemAsDeletedAction || action?.removeChatItemAction) {
      const id = (action.markChatItemAsDeletedAction ?? action.removeChatItemAction).targetItemId;
      if (id) forget([id]);
    } else {
      const author = (action?.markChatItemsByAuthorAsDeletedAction ?? action?.removeChatItemByAuthorAction)?.externalChannelId;
      if (author) forget([...state.authors].filter(([, by]) => by === author).map(([id]) => id));
    }
  }
}

/** YouTube offers the most relevant messages first and then every message. */
function choices(chat: Json) {
  const items: Json[] = chat.header?.liveChatHeaderRenderer?.viewSelector?.sortFilterSubMenuRenderer?.subMenuItems ?? [];
  ['top', 'live'].forEach((name, at) => {
    const to = items[at]?.continuation?.reloadContinuationData?.continuation;
    if (typeof to === 'string' && /^[\w%=.-]{10,2000}$/.test(to)) state.views[name] = to;
    if (items[at]?.selected) state.view = name;
  });
}

/** What the page came with. False while it is not there yet. */
export function first(data: Json): boolean {
  if (state.known) return true;
  const chat = data?.contents?.liveChatRenderer;
  const note = data?.contents?.messageRenderer;
  if (!chat && !note) return false;
  state.known = true;
  state.heard = Date.now();
  if (chat) { choices(chat); follow(chat.actions); state.stopped = !chat.continuations?.length; }
  else state.note = (text(note.text) || 'Chat is turned off for this live stream.').slice(0, 300);
  return true;
}

function next(status: number, body: Json) {
  const chat = body?.continuationContents?.liveChatContinuation;
  // An answer without a chat in it says nothing about the chat, so it is a failure and not the end.
  if (status !== 200 || !chat) { state.failed = true; return; }
  state.failed = false;
  state.heard = Date.now();
  follow(chat.actions);
  state.stopped = !chat.continuations?.length;
}

/** The reader's browser profile never signs in. Until the page says itself that nobody is signed in, nothing of it is read. */
function guest(): boolean {
  try { return (window as Json).ytcfg?.get?.('LOGGED_IN') === false; } catch { return false; }
}

/** The website may move on inside its document. Without the mark and the very chat that was asked for, it is another page. */
function still(): boolean {
  if (location.pathname !== PATH || !location.search.slice(1).split('&').includes(MARK)) return false;
  const asked = new URLSearchParams(state.address);
  const now = new URLSearchParams(location.search);
  const names = ['v', 'continuation'];
  return names.some(name => asked.get(name)) && names.every(name => asked.get(name) === now.get(name));
}

/** Nothing on this page can be seen, focused, tapped or typed in. */
function seal(): boolean {
  const root = document.documentElement;
  if (!root) return false;
  root.inert = true;
  root.style.setProperty('visibility', 'hidden', 'important');
  if (document.activeElement instanceof HTMLElement && document.activeElement !== document.body) document.activeElement.blur();
  return root.inert;
}

/** The part of the chat's address that belongs to reading it. Everything else there takes part in the chat. */
const reads = (path: string) => /^\/youtubei\/v1\/live_chat\/get_live_chat$/.test(path);
const takesPart = (path: string) => /^\/youtubei\/v1\/(live_chat|flag|like|subscription|comment|ypc)\b/.test(path) && !reads(path);

/** True when this document is the chat that is only read. It has to run before the website's first script. */
export function startChat(location: Pick<Location, 'pathname' | 'search'>): boolean {
  if (location.pathname !== PATH || !location.search.slice(1).split('&').includes(MARK)) return false;
  state.doc = `${Date.now()}.${Math.random()}`;
  state.address = location.search;
  const pathOf = (input: RequestInfo | URL) => {
    try { return new URL(typeof input === 'string' ? input : input instanceof URL ? input.href : input.url, document.baseURI).pathname; } catch { return ''; /* The browser refuses it by itself. */ }
  };
  const open = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function (this: XMLHttpRequest, method: string, url: string | URL, ...rest: unknown[]) {
    if (takesPart(pathOf(url))) throw new TypeError('This page only reads the chat');
    return (open as (...all: unknown[]) => void).call(this, method, url, ...rest);
  } as typeof open;
  const beacon = navigator.sendBeacon;
  navigator.sendBeacon = (url, data) => !takesPart(pathOf(url)) && beacon.call(navigator, url, data);
  const own = window.fetch;
  window.fetch = function (this: unknown, input: RequestInfo | URL, init?: RequestInit) {
    const path = pathOf(input);
    if (takesPart(path)) return Promise.reject(new TypeError('This page only reads the chat'));
    const reply = own.call(window, input, init);
    if (reads(path)) reply.then(async response => {
      let body: Json = null;
      try { body = await response.clone().json(); } catch { /* A failure page is not JSON. */ }
      try { if (still() && guest()) next(response.status, body); } catch { console.warn('YouTube: a chat answer did not read'); }
    }, () => { state.failed = true; });
    return reply;
  } as typeof window.fetch;
  seal();
  const look = setInterval(() => { seal(); if (still() && guest() && first((window as Json).ytInitialData)) clearInterval(look); }, 100);
  document.addEventListener('focusin', seal, true);
  return true;
}

const chat: Control = (args: Json) => {
  if (!state.doc || typeof args?.key !== 'string' || !state.address.slice(1).split('&').includes(args.key)) return { here: false };
  if (!still() || !guest() || !seal()) return { here: false };
  const after = args.doc === state.doc ? Number(args.after) || 0 : 0;
  const waiting = state.entries.filter(entry => entry.n > after);
  const answer = {
    here: true, doc: state.doc, known: state.known, note: state.note, stopped: state.stopped, failed: state.failed,
    // Entries the app never got are gone, so it starts again with everything that is still here.
    reset: after < state.dropped,
    quiet: state.heard ? Date.now() - state.heard : 0, view: state.view, views: state.views,
    after: state.count, more: false, entries: [] as Omit<Entry, 'size'>[],
  };
  const part: Entry[] = [];
  let size = bytes(answer);
  for (const entry of waiting) {
    if (part.length && (part.length >= PART || size + entry.size > PART_SIZE)) break;
    part.push(entry);
    size += entry.size;
  }
  return { ...answer, after: part.at(-1)?.n ?? after, more: waiting.length > part.length, entries: part.map(({ size: _, ...entry }) => entry) };
};

export const chatControls = { chat };
