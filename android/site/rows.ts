import type { Control } from '@moksha/page';
import { allowed, alone, go, here } from './browse.ts';
import { current } from './player.ts';
import { isVideo } from './values.ts';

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
  const found = open(path) ? rowsOf(id) : [];
  if (act === 'take' && (found.length > 1 || found.length === 1 && !alone(path, id, entry))) return 'unclear';
  if (act === 'forget' && found.length > 1) return 'unclear';
  return found[0] ?? null;
}

/** An entry of the menu of this very row, by the name YouTube gave it in the list. */
export function entryOf(choice: Choice) {
  const row = rowFor(choice);
  if (!row || row === 'unclear' || opened.row !== row || opened.path !== choice.path || opened.id !== choice.id) return null;
  const found = [...document.querySelectorAll<HTMLElement>('[role=menuitem], ytm-menu-item button')].filter(one => one.getClientRects().length > 0 && one.textContent?.trim() === choice.text);
  return found[0] ?? null;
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
