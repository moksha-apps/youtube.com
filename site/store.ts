import type { PageRuntime } from '@moksha/page';
import type { Row } from './normalize.ts';
import type { Json } from './values.ts';

/**
 * What the page holds for one list. The app reads `batches` parts in order from the `batch` feed,
 * under `<list>/<run>/<number>`.
 */
interface List { run: string; batches: number; more: boolean; problem: string; /** There is more, but the list is as long as it may get. */ cut?: boolean; known: Set<string>; /** Where its answers said that it goes on. */ ends: Set<string> }

const LISTS_MAX = 40;
const ROWS_MAX = 40;
const BYTES_MAX = 150_000;
/** Nobody scrolls further than this, and the phone holds every row. */
const LIST_MAX = 2_000;
const lists = new Map<string, List>();
const told = new Map<string, string>();
let runs = 0;
let page: PageRuntime | null = null;
/** How many answers each list has had, also those it could not use. */
const counts = new Map<string, number>();
let stays: (key: string) => boolean = () => false;

/** `kept` names the lists that are on the screen, which must not be let go. */
export function connect(runtime: PageRuntime, kept: (key: string) => boolean) { page = runtime; stays = kept; }

/** The same feed has another name in each page, because the host proves the account of each page by itself. */
const both = (name: string) => [name, `player${name[0]!.toUpperCase()}${name.slice(1)}`];

export function info(key: string, value: Json) {
  const encoded = JSON.stringify(value);
  if (told.get(key) === encoded) return;
  told.delete(key);
  told.set(key, encoded);
  if (told.size > LISTS_MAX) told.delete(told.keys().next().value!);
  for (const name of both('info')) page?.feed(name, key).set(value);
}

export const holds = (key: string) => lists.has(key);
export const containsRow = (key: string, run: string, id: string) => {
  const list = lists.get(key);
  return list?.run === run && list.known.has(id);
};
export const replies = (key: string) => counts.get(key) ?? 0;

function announce(key: string, { run, batches, more, cut = false, problem }: Omit<List, 'known' | 'ends'>) {
  counts.set(key, replies(key) + 1);
  if (counts.size > LISTS_MAX * 5) for (const old of counts.keys()) if (old !== key && !lists.has(old)) { counts.delete(old); break; }
  for (const name of both('timeline')) page?.feed(name, key).set({ run, batches, more, cut, problem, replies: replies(key) });
}

function open(key: string): List {
  const fresh: List = { run: `${Date.now().toString(36)}-${++runs}`, batches: 0, more: true, problem: '', known: new Set(), ends: new Set() };
  lists.delete(key);
  lists.set(key, fresh);
  if (lists.size > LISTS_MAX) for (const old of lists.keys()) if (old !== key && !stays(old)) { lists.delete(old); counts.delete(old); break; }
  return fresh;
}

/** The host takes a limited amount at once, so a long reply is given in parts. */
function send(key: string, current: List, rows: Row[]) {
  let part: Row[] = [];
  let bytes = 0;
  const flush = () => {
    if (!part.length) return;
    const at = `${key}/${current.run}/${current.batches++}`;
    for (const name of both('batch')) page?.feed(name, at).publish(part.map(({ key: id, ...value }) => ({ key: id, value })), { complete: true });
    part = [];
    bytes = 0;
  };
  for (const row of rows) {
    const size = JSON.stringify(row).length * 1.15;
    if (part.length >= ROWS_MAX || bytes + size > BYTES_MAX) flush();
    part.push(row);
    bytes += size;
  }
  flush();
}

/** Starts a list, or adds to it. `ends` says where YouTube goes on after these rows. Without it nobody knows whether that moved. */
export function accept(key: string, rows: Row[], more: boolean, append: boolean, ends: string[] = []) {
  // Next rows of a list that was let go would stand there without the first ones.
  if (append && !lists.has(key)) return reject(key, 'failed');
  const current = append ? lists.get(key)! : open(key);
  // The lists in use are the last to go.
  lists.delete(key);
  lists.set(key, current);
  const fresh = rows.filter(row => !current.known.has(row.key) && current.known.add(row.key));
  // There is more, and still not one row. That does not make the list empty.
  if (append && more && !current.known.size) return reject(key, 'failed');
  current.problem = '';
  // Rows that were here already are not the end while the list goes on from another place. The app counts how often that
  // happens. The same place again would only bring the same answer.
  const moved = !ends.length || ends.some(end => !current.ends.has(end));
  for (const end of ends) current.ends.add(end);
  const goes = more && (!append || fresh.length > 0 || moved);
  current.cut = current.known.size > LIST_MAX || goes && current.known.size === LIST_MAX;
  current.more = goes && !current.cut;
  send(key, current, fresh);
  announce(key, current);
}

/** A creation result adds a row, without signalling completion of a request for the next page. */
export function appendCreated(key: string, row: Row) {
  const list = lists.get(key);
  if (!list || list.known.has(row.key) || list.known.size >= LIST_MAX || list.cut || list.problem) return false;
  list.known.add(row.key);
  send(key, list, [row]);
  announce(key, list);
  return true;
}

export function reject(key: string, problem: 'failed' | 'limit' | 'changed' | 'account') {
  const current = lists.get(key);
  if (current) current.problem = problem;
  // Without a run the app keeps the rows it has.
  announce(key, current ?? { run: '', batches: 0, more: true, problem });
}
