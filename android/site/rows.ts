import type { Control } from '@moksha/page';
import { allowed, go, here } from './browse.ts';
import { current } from './player.ts';
import { isVideo } from './values.ts';

const ROWS = 'ytm-playlist-video-renderer, ytm-compact-video-renderer, yt-lockup-view-model, ytm-video-with-context-renderer, ytm-video-card-renderer';
/** The list next to a playing video is not a page of its own. */
const NEXT_TO = 'related:';
const rowsOf = (id: string) => [...document.querySelectorAll<HTMLElement>(ROWS)].filter(row => row.getClientRects().length > 0 && row.querySelector(`a[href*="${id}"]`));

/** The row whose menu was opened last. A menu itself does not say whose it is. */
let opened = { id: '', at: 0 };

/** An entry of the menu of this video, by the name YouTube gave it in the list. */
export const entryOf = (id: string, text: string) => opened.id !== id ? null
  : [...document.querySelectorAll<HTMLElement>('[role=menuitem], ytm-menu-item button')].find(one => one.getClientRects().length > 0 && one.textContent?.trim() === text) ?? null;

export const rowControls = {
  /** Opens the website's own menu of a video in a list, and says whether the entry is there. */
  rowMenu: ({ path, id, text, act }: { path: string; id: string; text: string; act: string }) => {
    if (!isVideo(id) || !path.startsWith(NEXT_TO) && !allowed(path)) throw new Error('A menu needs a video and a page');
    if (path.startsWith(NEXT_TO)) { if (current() !== path.slice(NEXT_TO.length)) return { ready: false }; }
    else { go(path); if (here() !== path) return { ready: false }; }
    const found = rowsOf(id);
    // The page does not say which of two rows is which, and the wrong one would be taken out.
    if (act === 'take' && found.length > 1) return { ready: false, twice: true };
    if (entryOf(id, text)) return { ready: true };
    // The website takes a moment to open it, and a second press would undo the first.
    if (Date.now() - opened.at < 3000) return { ready: false };
    const button = [...found[0]?.querySelectorAll<HTMLElement>('button') ?? []].at(-1);
    if (button) { opened = { id, at: Date.now() }; button.click(); }
    return { ready: false };
  },
  /** Puts away a menu that was not used. */
  rowDone: () => {
    opened = { id: '', at: 0 };
    if (location.hash === '#bottom-sheet') history.back();
    return { done: true };
  },
} satisfies Record<string, Control>;
