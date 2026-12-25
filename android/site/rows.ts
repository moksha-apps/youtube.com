import type { Control } from '@moksha/page';
import { allowed, go, here } from './browse.ts';
import { current } from './player.ts';
import { all, find, isVideo, listIn, source, text as words, type Json } from './values.ts';

const ROWS = 'ytm-playlist-video-renderer, ytm-compact-video-renderer, yt-lockup-view-model, ytm-video-with-context-renderer, ytm-video-card-renderer';
/** The list next to a playing video is not a page of its own. */
const NEXT_TO = 'related:';
const rowsOf = (id: string) => [...document.querySelectorAll<HTMLElement>(ROWS)].filter(row => row.getClientRects().length > 0 && row.querySelector(`a[href*="${id}"]`));

/** What was chosen for a video in a list. `entry` is the video's own place in a playlist. */
export interface Choice { path: string; id: string; act: string; text: string; entry: string }

/** The row whose menu was opened last. A menu itself does not say whose it is. */
let opened: { path: string; id: string; at: number; row: Element | null } = { path: '', id: '', at: 0, row: null };

const open = (path: string) => path.startsWith(NEXT_TO) ? current() === path.slice(NEXT_TO.length) : here() === path;

/** The row that was meant, or nothing when the page cannot tell it from another of the same video. */
function rowFor({ path, id, act, entry }: Choice) {
  const all = open(path) ? rowsOf(id) : [];
  // A playlist can hold a video twice, and the last playlist's rows can be there for a moment. Each row knows its own list and place.
  const found = act !== 'take' ? all : all.filter(row => !!entry && source(row)?.setVideoId === entry && [...row.querySelectorAll('a[href]')].some(link => listIn(link.getAttribute('href')) === listIn(path)));
  if (act === 'take' && found.length > 1) return 'unclear';
  if (act === 'forget' && found.length > 1) return 'unclear';
  return found[0] ?? null;
}

const entries = (text: string) => [...document.querySelectorAll<HTMLElement>('[role=menuitem], ytm-menu-item button')].filter(one => one.getClientRects().length > 0 && one.textContent?.trim() === text);

/**
 * What an entry of a menu would send. A menu can come late, when another row's has been asked for, so its own words are not enough.
 * In the newer menus only some entries hold their data. Those have to be the row's own, and then the row says what the others send.
 */
function sends(entry: Element, row: Element): Json {
  const menu = entry.closest('yt-list-view-model');
  if (!menu) return source(entry.closest('ytm-menu-service-item-renderer'));
  const shown = [...menu.querySelectorAll('yt-list-item-view-model')];
  const meant = all(source(row), 'listItemViewModel');
  const known = shown.filter(one => source(one));
  const same = shown.length === meant.length && known.length > 0 && shown.every((one, at) => one.textContent?.trim() === words(meant[at]!.title)
    && (!source(one) || JSON.stringify(source(one)) === JSON.stringify(meant[at])));
  return same ? meant[shown.indexOf(entry.closest('yt-list-item-view-model')!)] ?? null : null;
}
function fits(entry: Element, row: Element, { path, id, act, entry: place }: Choice) {
  // The two rows of a video that is in a playlist twice can have menus that only differ in what is taken out, so that entry has to say it itself.
  const data = act === 'take' ? source(entry.closest('ytm-menu-service-item-renderer, yt-list-item-view-model')) : sends(entry, row);
  if (act !== 'later' && act !== 'take') { const token = find(data, 'feedbackToken'); return !!token && JSON.stringify(source(row) ?? '').includes(token); }
  const edit = find(data, 'playlistEditEndpoint');
  if (edit?.actions?.length !== 1) return false;
  return act === 'later' ? edit.playlistId === 'WL' && edit.actions[0].addedVideoId === id : edit.playlistId === listIn(path) && !!place && edit.actions[0].setVideoId === place;
}

/** What tells YouTube which suggestion or which part of the history is meant. */
export const tokenOf = (choice: Choice) => { const entry = entryOf(choice); return String(entry && opened.row && find(sends(entry, opened.row), 'feedbackToken') || ''); };

/** An entry of the menu of this very row, by the name YouTube gave it in the list. */
export function entryOf(choice: Choice) {
  const row = rowFor(choice);
  if (!row || row === 'unclear' || opened.row !== row || opened.path !== choice.path || opened.id !== choice.id) return null;
  const found = entries(choice.text).filter(entry => fits(entry, row, choice));
  return found.length === 1 ? found[0]! : null;
}

export const rowControls = {
  /** Opens the website's own menu of a video in a list, and says whether the entry is there. */
  rowMenu: (choice: Choice) => {
    const { path, id } = choice;
    if (!isVideo(id) || !path.startsWith(NEXT_TO) && !allowed(path)) throw new Error('A menu needs a video and a page');
    if (!path.startsWith(NEXT_TO)) go(path);
    if (!open(path)) return { ready: false };
    const row = rowFor(choice);
    if (row === 'unclear') return { ready: false, twice: true };
    if (entryOf(choice)) return { ready: true };
    // The website takes a moment to open it, and a second press would undo the first.
    if (Date.now() - opened.at < 3000) return { ready: false };
    const button = [...row?.querySelectorAll<HTMLElement>('button') ?? []].at(-1);
    // A menu that is still open belongs to another row, and does not say so.
    if (row && entries(choice.text).length) { rowControls.rowDone(); opened.at = Date.now() - 2_000; return { ready: false }; }
    if (row && button) { opened = { path, id, at: Date.now(), row }; button.click(); }
    return { ready: false };
  },
  /** Puts away a menu that was not used. */
  rowDone: () => {
    opened = { path: '', id: '', at: 0, row: null };
    if (location.hash === '#bottom-sheet') history.back();
    return { done: true };
  },
} satisfies Record<string, Control>;
