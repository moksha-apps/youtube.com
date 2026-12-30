import type { Control } from '@moksha/page';
import { allowed, here } from './browse.ts';
import { current } from './player.ts';
import { isVideo, only, shownAt, source } from './values.ts';

const ROWS = 'ytm-playlist-video-renderer, ytm-compact-video-renderer, yt-lockup-view-model, ytm-video-with-context-renderer, ytm-video-card-renderer';

export const rowIsCurrent = (path: string) => path.startsWith('related:') ? current() === path.slice(8) : allowed(path) && here() === path;

/** Opening the overflow menu changes nothing. The command still checks the actual playlist edit on the menu item. */
export function openVideoMenu(path: string, id: string) {
  if (!isVideo(id) || !rowIsCurrent(path)) return false;
  if ([...document.querySelectorAll('[role=menuitem], ytm-menu-item')].some(shownAt)) return false;
  const row = only([...document.querySelectorAll<HTMLElement>(ROWS)].filter(one => {
    const data = source(one);
    return (data?.videoId ?? data?.contentId) === id;
  }));
  if (!row) return false;
  const menu = only([...row.querySelectorAll<HTMLElement>('button')].filter(button =>
    !button.matches(':disabled, [aria-disabled=true]') && (button.getAttribute('aria-haspopup') === 'menu'
      || /^(more actions|more options|action menu)$/i.test(button.getAttribute('aria-label') ?? ''))));
  menu?.click();
  return !!menu;
}

export const rowControls = {
  /** Whether a video stands in the open list more than once, so that its ID alone does not say which row is meant. It presses nothing. */
  rowMenu: ({ path, id }: { path: string; id: string; act?: string; text?: string; entry?: string }) => {
    if (!isVideo(id) || !allowed(path)) throw new Error('A row needs a video and a page');
    const rows = here() !== path ? [] : [...document.querySelectorAll<HTMLElement>(ROWS)].filter(row => row.getClientRects().length > 0 && row.querySelector(`a[href*="${id}"]`));
    return rows.length > 1 ? { ready: false, twice: true } : { ready: false };
  },
} satisfies Record<string, Control>;
