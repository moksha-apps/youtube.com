import { ownerId } from './identity.ts';
import type { Json } from './values.ts';

/** One answer YouTube gave to its own page. `kind` is the address after `/youtubei/v1/`, or `page` for the first data of a page it moved to.
 * `owner` is whose page asked. An answer that comes after the page went to somebody else belongs to neither.
 * `mark` names the rows that `next` asked for. YouTube gives each of its buttons and each end of a list its own. It stays in the page. */
export interface Answer { kind: string; status: number; body: Json; sentAt: number; path: string; asked: Json; owner?: string | null; mark?: string; suggestion?: string }

function operation(address: string) {
  try {
    const url = new URL(address, document.baseURI);
    if (url.origin === location.origin) return /^\/youtubei\/v1\/([\w/]+)$/.exec(url.pathname)?.[1];
  } catch { /* Let fetch handle invalid input. */ }
  return undefined;
}
/** Only these say in their question what they change, and a write is confirmed only for the thing it names. */
const WRITES = /^(like|subscription|browse\/edit_playlist|playlist|comment|feedback|live_chat\/send|notification\/modify|flag)/;
const READS = /^(browse|search|next|guide|get_panel$|get_watch$|get_transcript$|reel|account|notification|player$)/;

/** What a write asked for, without the part that says who asks. The website packs its questions. */
async function question(request: Request | null, body: unknown): Promise<Json> {
  try {
    let raw: string;
    if (typeof body === 'string') raw = body;
    else {
      const bytes = body instanceof Uint8Array ? body : new Uint8Array(await request!.arrayBuffer());
      const packed = bytes[0] === 0x1f && bytes[1] === 0x8b;
      const whole = new Response(bytes as BodyInit);
      raw = await (packed ? new Response(whole.body!.pipeThrough(new DecompressionStream('gzip'))) : whole).text();
    }
    const { context: _, ...asked } = JSON.parse(raw);
    return asked;
  } catch { return null; }
}

/** The browser's own fetch, so that what this module asks for is not taken for an answer to the website. */
export let direct: typeof fetch;

/**
 * Reads a copy of what YouTube answers its own page. Nothing is added to a request and nothing is sent again.
 * It has to be in place before the website's first script, which is when a page module starts.
 */
export function listen(take: (answer: Answer) => void) {
  const own = window.fetch;
  direct = own.bind(window);
  window.fetch = function (this: unknown, input: RequestInfo | URL, init?: RequestInit) {
    const address = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
    const kind = operation(address);
    if (!kind || !READS.test(kind) && !WRITES.test(kind)) return own.call(window, input, init);
    const sentAt = Date.now();
    const owner = ownerId();
    const path = location.pathname + location.search;
    const said = WRITES.test(kind) || kind === 'next' ? question(input instanceof Request ? input.clone() : null, init?.body) : Promise.resolve(null);
    const reply = own.call(window, input, init);
    reply.then(async response => {
      if (!response.url || operation(response.url) !== kind) return;
      const copy = response.clone();
      let body: Json = null;
      try { body = await copy.json(); } catch { /* A failure page is not JSON. */ }
      let what = kind;
      if (kind === 'get_watch') {
        // A playlist that moves on gets the video and what is next to it at once. Only the second is used.
        body = [body].flat().find(part => part?.watchNextResponse)?.watchNextResponse ?? null;
        what = 'next';
      }
      const asked = await said;
      try { take({ kind: what, status: response.status, body, sentAt, path, asked: kind === 'next' ? null : asked, owner, mark: kind === 'next' && typeof asked?.continuation === 'string' ? asked.continuation : undefined }); }
      catch { console.warn('YouTube: an answer did not read'); }
    }, () => { /* The website sees its own failure. */ });
    return reply;
  } as typeof window.fetch;
  pages(take);
}

// Capture which edit started the request, even if the same words appear again before its reply.
let suggestionRequest = '';
export function expectingSuggestions(request: string) { suggestionRequest = request; }

/** A move inside the website reads the data of the new page from the page's own address, with `pbj=1`. */
function pages(take: (answer: Answer) => void) {
  const open = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function (this: XMLHttpRequest, ...given: any[]) {
    const here = location.pathname + location.search;
    const address = new URL(String(given[1]), document.baseURI);
    address.hash = '';
    const requested = address.href;
    const owner = ownerId();
    if (address.origin === location.origin && address.pathname === '/complete/search') {
      const suggestion = suggestionRequest;
      const sentAt = Date.now();
      this.addEventListener('load', () => {
        if (this.responseURL !== requested) return;
        // The answer is a call with a list in it.
        try { take({ kind: 'suggest', suggestion, status: this.status, body: JSON.parse(this.responseText.replace(/^[^[{]*/, '').replace(/\)[;\s]*$/, '')), sentAt, path: here, asked: null, owner }); }
        catch { console.warn('YouTube: suggestions did not read'); }
      }, { once: true });
    }
    if (address.origin === location.origin && address.searchParams.get('pbj') === '1') {
      const sentAt = Date.now();
      address.searchParams.delete('pbj');
      this.addEventListener('load', () => {
        if (this.responseURL !== requested) return;
        try {
          const reply = this.responseType === 'json' ? this.response : JSON.parse(this.responseText.replace(/^\)\]\}'/, ''));
          const parts: Json[] = Array.isArray(reply) ? reply : [reply];
          // The reply also holds a token of the website. Only the page's data is taken from it.
          const body = parts.find(part => part?.response)?.response;
          if (body) take({ kind: 'page', status: this.status, body, sentAt, path: address.pathname + address.search, asked: null, owner });
        } catch { console.warn('YouTube: a page did not read'); }
      }, { once: true });
    }
    return (open as any).apply(this, given);
  } as typeof open;
}

const LETTERS: Record<string, string> = { n: '\n', r: '\r', t: '\t', b: '\b', f: '\f' };

/** The data YouTube writes into each document it sends. */
export function initialData(html: string, field: 'ytInitialData' | 'ytInitialPlayerResponse' = 'ytInitialData'): Json {
  const marker = field + ' = ';
  const start = html.indexOf(marker);
  if (start < 0) return null;
  let raw = html.slice(start + marker.length, html.indexOf('</script>', start)).trim().replace(/;$/, '');
  if (raw.startsWith("'")) {
    raw = raw.slice(1, raw.lastIndexOf("'"))
      .replace(/\\(?:x([0-9a-fA-F]{2})|u([0-9a-fA-F]{4})|([\s\S]))/g, (_, hex, wide, letter) => hex || wide ? String.fromCharCode(parseInt(hex || wide, 16)) : LETTERS[letter] ?? letter);
  }
  try { return JSON.parse(raw); } catch { return null; }
}
