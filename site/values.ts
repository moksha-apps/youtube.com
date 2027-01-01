/** Anything YouTube sends. Its shape changes without notice, so every read allows for a missing part. */
export type Json = any;

export const text = (value: Json): string => {
  if (value == null) return '';
  if (typeof value === 'string') return value;
  if (typeof value.content === 'string') return value.content;
  if (typeof value.simpleText === 'string') return value.simpleText;
  if (Array.isArray(value.runs)) return value.runs.map((run: Json) => run?.text ?? '').join('');
  return '';
};

/** The first value under `key`, however deep. For parts YouTube wraps differently from page to page. */
export function find(node: Json, key: string, depth = 14): Json {
  if (!node || typeof node !== 'object' || depth < 0) return undefined;
  if (!Array.isArray(node) && node[key] !== undefined) return node[key];
  for (const part of Object.values(node)) {
    const found = find(part, key, depth - 1);
    if (found !== undefined) return found;
  }
  return undefined;
}

export function all(node: Json, key: string, into: Json[] = [], depth = 18): Json[] {
  if (!node || typeof node !== 'object' || depth < 0) return into;
  if (!Array.isArray(node) && node[key] !== undefined) into.push(node[key]);
  for (const part of Object.values(node)) all(part, key, into, depth - 1);
  return into;
}

/** YouTube writes one and the same mark with and without its escapes. */
export const even = (mark: Json): string => {
  if (typeof mark !== 'string') return '';
  try { return decodeURIComponent(mark); } catch { return mark; }
};
/** What a button or the end of a list asks YouTube for. Every new end has another one. */
export const markOf = (node: Json) => even(find(node, 'continuationCommand')?.token);
export const endsOf = (node: Json): string[] => all(node, 'continuationItemRenderer').map(markOf).filter(Boolean);

/** The smallest picture at least `width` wide, or the widest there is. */
export function picture(value: Json, width: number): string {
  const sources: Json[] = value?.sources ?? value?.thumbnails ?? value?.image?.sources ?? [];
  let best: Json;
  for (const source of sources) {
    if (!source?.url) continue;
    const wide = source.width ?? 0;
    if (!best || (best.width ?? 0) < width ? wide >= (best?.width ?? 0) : wide >= width && wide < best.width) best = source;
  }
  const url = String(best?.url ?? '');
  return url.startsWith('//') ? `https:${url}` : url;
}

/** Leaves out empty fields, since a record that crosses to the screen has a size limit. */
export function trim<T extends Json>(value: T): T {
  for (const key of Object.keys(value as object)) {
    const part = (value as Json)[key];
    if (part === undefined || part === null || part === '' || part === false || Array.isArray(part) && !part.length) delete (value as Json)[key];
  }
  return value;
}

const ID = /^[\w-]{11}$/;
export const isVideo = (id: unknown): id is string => typeof id === 'string' && ID.test(id);

/** An explicit zero means the start. Missing or malformed times have no destination. */
export function seconds(value: unknown): number | undefined {
  if (typeof value === 'number' && Number.isInteger(value) && value >= 0 && value < 100000000) return value;
  if (typeof value === 'string' && /^[0-9]{1,8}$/.test(value)) return Number(value);
  return undefined;
}

/** Shared links can use seconds, 90s or 1h2m3s. Keep a real zero distinct from a missing time. */
function sharedTime(value: string) {
  const plain = seconds(value);
  if (plain !== undefined) return plain;
  const parts = /^(?:([0-9]{1,5})h)?(?:([0-9]{1,7})m)?(?:([0-9]{1,8})s)?$/.exec(value);
  if (!parts || !value) return undefined;
  return seconds(Number(parts[1] ?? 0) * 3600 + Number(parts[2] ?? 0) * 60 + Number(parts[3] ?? 0));
}

/** Keep links from descriptions, comments and chat in the player, including its active discussion. */
function sharedVideo(to: URL, own: boolean): string | undefined {
  const query = to.searchParams;
  const watch = own && to.pathname === '/watch';
  const id = watch ? query.get('v') : to.hostname === 'youtu.be'
    ? /^\/([\w-]{11})\/?$/.exec(to.pathname)?.[1]
    : own ? /^\/(?:live|embed)\/([\w-]{11})\/?$/.exec(to.pathname)?.[1] : undefined;
  if (!isVideo(id) || query.getAll('v').length !== (watch ? 1 : 0) || query.has('end') || query.has('clip')) return;
  const path = new URLSearchParams({ v: id });
  for (const [key, pattern] of [['list', /^[\w-]{2,128}$/], ['index', /^\d{1,6}$/], ['lc', /^[\w.-]{1,256}$/]] as const) {
    const values = query.getAll(key);
    if (values.length > 1 || values.length === 1 && !pattern.test(values[0]!)) return;
    if (values.length) path.set(key, values[0]!);
  }
  if (path.has('index') && !path.has('list')) return;
  const times = [...query.getAll('t'), ...query.getAll('start'), ...query.getAll('time_continue')];
  if (to.hash.startsWith('#t=')) times.push(to.hash.slice(3));
  else if (to.hash) return;
  if (times.length) {
    const time = times.length === 1 ? sharedTime(times[0]!) : undefined;
    if (time === undefined) return;
    path.set('t', String(time));
  }
  return '/watch?' + path;
}

/** Where an endpoint leads: a path on YouTube, or a full address anywhere else. */
export function target(endpoint: Json): string {
  if (!endpoint) return '';
  const at = endpoint.innertubeCommand ?? endpoint;
  const watch = at.watchEndpoint;
  if (watch?.videoId) {
    const query = new URLSearchParams({ v: watch.videoId });
    if (watch.playlistId) query.set('list', watch.playlistId);
    const time = seconds(watch.startTimeSeconds);
    if (time !== undefined) query.set('t', String(time));
    // A notification can carry its highlighted comment only in the accompanying web URL.
    const link = at.commandMetadata?.webCommandMetadata?.url;
    if (isVideo(watch.videoId) && typeof link === 'string' && link.includes('lc=')) {
      try {
        const to = new URL(link, 'https://m.youtube.com');
        const ids = to.searchParams.getAll('lc');
        if (['https://m.youtube.com', 'https://www.youtube.com', 'https://youtube.com'].includes(to.origin) &&
            !to.username && !to.password && to.pathname === '/watch' && to.searchParams.getAll('v').length === 1 &&
            to.searchParams.get('v') === watch.videoId && ids.length === 1 && /^[a-zA-Z0-9._-]{1,256}$/.test(ids[0]!)) {
          query.set('lc', ids[0]!);
        }
      } catch { /* The watch endpoint still identifies the video. */ }
    }
    return `/watch?${query}`;
  }
  if (at.reelWatchEndpoint?.videoId) return `/shorts/${at.reelWatchEndpoint.videoId}`;
  const url: string = at.urlEndpoint?.url ?? at.commandMetadata?.webCommandMetadata?.url ?? '';
  const base: string = at.browseEndpoint?.canonicalBaseUrl ?? '';
  // The tabs of a channel all name the channel's address. Their own is longer.
  if (at.browseEndpoint) return (base && !url.startsWith(`${base}/`) ? base : '') || (url.startsWith('/') ? url : at.browseEndpoint.browseId?.startsWith('UC') ? `/channel/${at.browseEndpoint.browseId}` : '');
  if (!url) return '';
  try {
    let to = new URL(url, 'https://m.youtube.com');
    const own = () => ['https://m.youtube.com', 'https://www.youtube.com', 'https://youtube.com'].includes(to.origin) &&
      !to.username && !to.password;
    // YouTube's own way out names where it goes. That address is as unknown as any other, so it is checked like one.
    const out = own() && to.pathname === '/redirect' ? to.searchParams.get('q') : null;
    if (out) to = new URL(out);
    if (to.username || to.password || to.protocol !== 'https:' && to.protocol !== 'http:') return '';
    if (to.protocol === 'https:' && !to.port) {
      const video = sharedVideo(to, own());
      if (video) return video;
      // Never pass an ambiguous ID or an unsupported clip through the player's partial path parser.
      if (own() && /^\/(?:watch$|embed\/|live\/)/.test(to.pathname)) return to.href;
    }
    if (own()) return to.pathname + to.search;
    return to.href;
  } catch { return ''; }
}

export interface Rich { text: string; links?: [number, number, string][] }

/** Text with the links inside it, as start, length and where each leads. */
export function rich(value: Json, max = 6000): Rich {
  const whole = text(value);
  const links: [number, number, string][] = [];
  if (Array.isArray(value?.runs)) {
    let at = 0;
    for (const run of value.runs) {
      const size = run?.text?.length ?? 0;
      const to = target(run?.navigationEndpoint);
      if (to) links.push([at, size, to]);
      at += size;
    }
  }
  for (const run of Array.isArray(value?.commandRuns) ? value.commandRuns : []) {
    const to = target(run?.onTap);
    if (to) links.push([run.startIndex ?? 0, run.length ?? 0, to]);
  }
  const shown = whole.slice(0, max);
  const kept = links.filter(([start, size]) => Number.isInteger(start) && Number.isInteger(size) &&
    start >= 0 && size > 0 && size <= shown.length - start).slice(0, 80);
  return kept.length ? { text: shown, links: kept } : { text: shown };
}

/** What the website drew an element from. Its own ids are there, while names and titles can be shared by two things. */
export const source = (element: Element | null | undefined): Json => (element as Json)?.data ?? null;

/** The list an address of the website is about. */
export const listIn = (address: string | null | undefined) => { try { return new URL(address!, location.origin).searchParams.get('list'); } catch { return null; } };

/** Whether scrolling could bring it into the window. What the website parks beside or above the page, or beside a list, is there for nobody. */
function reachable(element: Element): boolean {
  let box = element.getBoundingClientRect();
  for (let around = element.parentElement; around && around !== document.body; around = around.parentElement) {
    if (around.scrollWidth <= around.clientWidth && around.scrollHeight <= around.clientHeight || !/auto|scroll/.test(getComputedStyle(around).overflow)) continue;
    const frame = around.getBoundingClientRect();
    if (box.right + around.scrollLeft <= frame.left || box.bottom + around.scrollTop <= frame.top) return false;
    box = frame;
  }
  return box.right > 0 && box.left < innerWidth && box.bottom + scrollY > 0;
}

export const shownAt = (element: Element) => {
  const box = element.getBoundingClientRect();
  return box.width > 0 && box.height > 0 && getComputedStyle(element).visibility === 'visible' && reachable(element);
};

/** Whether some of it is in the window now, for what the website keeps ready just outside. */
export const inWindow = (element: Element) => {
  const box = element.getBoundingClientRect();
  return shownAt(element) && box.right > 0 && box.bottom > 0 && box.left < innerWidth && box.top < innerHeight;
};

/** The one button in sight that can be meant, or null when there are none or several. One that nobody can see is never meant. A button around another one counts as the same. */
export function only(found: HTMLElement[]): HTMLElement | null {
  const seen = found.filter(shownAt);
  const shown = seen.filter(one => !seen.some(other => other !== one && one.contains(other)));
  return shown.length === 1 ? shown[0]! : null;
}
