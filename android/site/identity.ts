import type { Json } from './values.ts';

export const ORIGIN = 'https://m.youtube.com';

/** The name of nobody. A person who is not signed in still has lists and settings of their own on this phone. */
export const GUEST = 'guest';

/** YouTube's own name for the account and channel in use. It never leaves the page: only its digest does. */
export function ownerId(): string | null {
  const read = (window as Json).ytcfg?.get;
  if (typeof read !== 'function' || location.origin !== ORIGIN) return null;
  const signedIn = read.call((window as Json).ytcfg, 'LOGGED_IN');
  if (signedIn === false) return GUEST;
  const id = read.call((window as Json).ytcfg, 'DATASYNC_ID');
  return signedIn === true && isOwner(id) ? id : null;
}

/**
 * The app speaks English and finds the website's buttons by their English names, so the website has to as well.
 * This is YouTube's own language choice for this browser. False while the page is on its way to the English one.
 */
export function inEnglish(): boolean {
  const language = (window as Json).ytcfg?.get?.('HL');
  if (typeof language !== 'string' || /^en\b/.test(language) || sessionStorage['moksha-language']) return true;
  sessionStorage['moksha-language'] = 'asked';
  const next = new URL(location.href);
  next.searchParams.set('hl', 'en');
  next.searchParams.set('persist_hl', '1');
  location.replace(next.href);
  return false;
}

/** Takes that choice out of the address again, which names the list on the page. */
export function tidyAddress() {
  const now = new URL(location.href);
  if (!now.searchParams.has('persist_hl')) return;
  now.searchParams.delete('hl');
  now.searchParams.delete('persist_hl');
  history.replaceState(history.state, '', now.href);
}

const isOwner = (id: unknown): id is string => typeof id === 'string' && /^\d{5,40}\|\|\d{0,40}$/.test(id);

/** Whose page some HTML from YouTube is, in the same form as [ownerId]. */
export function ownerIn(html: string): string | null {
  if (/"LOGGED_IN":\s*false/.test(html)) return GUEST;
  const id = /"DATASYNC_ID":\s*"([^"]{5,90})"/.exec(html)?.[1];
  return isOwner(id) ? id : null;
}

/** Whose data a reply of the website is, when it says so. */
export function signedOut(reply: Json): boolean {
  const tracked = (reply?.responseContext?.serviceTrackingParams ?? []).flatMap((one: Json) => one.params ?? []);
  return tracked.some((param: Json) => param?.key === 'logged_in' && param.value === '0');
}

function hash(value: string, seed: number): string {
  let a = 0xdeadbeef ^ seed, b = 0x41c6ce57 ^ seed;
  for (let at = 0; at < value.length; at++) {
    const code = value.charCodeAt(at);
    a = Math.imul(a ^ code, 2654435761);
    b = Math.imul(b ^ code, 1597334677);
  }
  a = Math.imul(a ^ a >>> 16, 2246822507) ^ Math.imul(b ^ b >>> 13, 3266489909);
  b = Math.imul(b ^ b >>> 16, 2246822507) ^ Math.imul(a ^ a >>> 13, 3266489909);
  return (b >>> 0).toString(16).padStart(8, '0') + (a >>> 0).toString(16).padStart(8, '0');
}

const digests = new Map<string, string>();

/** What the host compares for account proof. Another channel of the same person is another account. */
export function account(): string | null {
  const id = ownerId();
  if (id === null || id === GUEST) return id;
  let known = digests.get(id);
  if (!known) digests.set(id, known = hash(id, 11) + hash(id, 977));
  return known;
}
