import type { Control } from '@moksha/page';
import { allowed, here } from './browse.ts';
import { isVideo } from './values.ts';

const ROWS = 'ytm-playlist-video-renderer, ytm-compact-video-renderer, yt-lockup-view-model, ytm-video-with-context-renderer, ytm-video-card-renderer';

export const rowControls = {
  /** Whether a video stands in the open list more than once, so that its ID alone does not say which row is meant. It presses nothing. */
  rowMenu: ({ path, id }: { path: string; id: string; act?: string; text?: string; entry?: string }) => {
    if (!isVideo(id) || !allowed(path)) throw new Error('A row needs a video and a page');
    const rows = here() !== path ? [] : [...document.querySelectorAll<HTMLElement>(ROWS)].filter(row => row.getClientRects().length > 0 && row.querySelector(`a[href*="${id}"]`));
    return rows.length > 1 ? { ready: false, twice: true } : { ready: false };
  },
} satisfies Record<string, Control>;
