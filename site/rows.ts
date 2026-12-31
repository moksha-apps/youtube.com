import type { Control } from '@moksha/page';
import { allowed, here } from './browse.ts';
import { current, drawnControl, oneControl, underVideo } from './player.ts';
import { editableList } from './fresh.ts';
import { isVideo, listIn, source } from './values.ts';

const ROWS = 'ytm-playlist-video-renderer, ytm-compact-video-renderer, yt-lockup-view-model, ytm-video-with-context-renderer, ytm-video-card-renderer';

export const rowIsCurrent = (path: string) => path.startsWith('related:') ? current() === path.slice(8) : allowed(path) && here() === path;

/** Opening the overflow menu changes nothing. The command still checks the actual playlist edit on the menu item. */
export function openVideoMenu(path: string, id: string, entry: string) {
  const menu = underVideo(() => videoMenu(path, id, entry));
  menu?.click();
  return !!menu;
}

function videoMenu(path: string, id: string, entry: string) {
  if (!isVideo(id) || !rowIsCurrent(path)) return null;
  if ([...document.querySelectorAll('[role=menuitem], ytm-menu-item')].some(drawnControl)) return null;
  const row = oneControl([...document.querySelectorAll<HTMLElement>(ROWS)].filter(one => {
    const data = source(one);
    if (entry) return editableList(listIn(path)) && path === '/playlist?list=' + listIn(path) && one.matches('ytm-playlist-video-renderer') &&
      data?.videoId === id && data.setVideoId === entry;
    return one.matches('yt-lockup-view-model')
      ? data?.contentId === id && data.contentType !== 'LOCKUP_CONTENT_TYPE_PLAYLIST'
      : data?.videoId === id;
  }));
  if (!row) return null;
  const selector = row.matches('yt-lockup-view-model') ? 'button-view-model button' : 'button';
  return oneControl([...row.querySelectorAll<HTMLElement>(selector)].filter(button =>
    !button.closest(':disabled, [aria-disabled=true], [inert]') &&
      /^(more actions|more options|action menu)$/i.test((button.ariaLabel ?? button.getAttribute('aria-label') ?? '').trim())));
}

export const rowControls = {
  /** Whether a video stands in the open list more than once, so that its ID alone does not say which row is meant. It presses nothing. */
  rowMenu: ({ path, id }: { path: string; id: string; act?: string; text?: string; entry?: string }) => {
    if (!isVideo(id) || !allowed(path)) throw new Error('A row needs a video and a page');
    const rows = here() !== path ? [] : [...document.querySelectorAll<HTMLElement>(ROWS)].filter(row => row.getClientRects().length > 0 && row.querySelector(`a[href*="${id}"]`));
    return rows.length > 1 ? { ready: false, twice: true } : { ready: false };
  },
} satisfies Record<string, Control>;
