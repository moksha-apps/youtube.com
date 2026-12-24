import type { Control } from '@moksha/page';
import { GUEST, ownerId } from './identity.ts';
import type { Answer } from './network.ts';
import { current } from './player.ts';
import { info } from './store.ts';
import { all, text, type Json } from './values.ts';

interface Saved { id: string; title: string; privacy: string; on: boolean }

/** The playlists of the open video, in the order of the website's own list. */
let known: { video: string; items: Saved[] } = { video: '', items: [] };
const tell = () => info(`saves:${known.video}`, { items: known.items });

/** YouTube's answer when its list of playlists opens, or when the video goes in or out of one. */
export function saves({ kind, status, body, asked }: Answer) {
  const video = current();
  if (!video || !body || status !== 200 || ownerId() === GUEST) return;
  if (kind === 'playlist/get_add_to_playlist') {
    if (!JSON.stringify(asked ?? '').includes(video)) return;
    known = { video, items: all(body.contents, 'playlistAddToOptionRenderer').map(one => ({
      id: String(one.playlistId), title: text(one.title), privacy: String(one.privacy ?? ''), on: one.containsSelectedVideos === 'ALL',
    })).slice(0, 200) };
    tell();
  } else if (kind === 'browse/edit_playlist' && known.video === video && body.status !== 'STATUS_FAILED') {
    const list = known.items.find(one => one.id === asked?.playlistId);
    const act = (asked?.actions as Json[] | undefined)?.find(one => (one.addedVideoId ?? one.removedVideoId) === video);
    if (!list || !act) return;
    list.on = !!act.addedVideoId;
    tell();
  }
}

const rows = () => [...document.querySelectorAll<HTMLElement>('button.playlist-add-to-option')];

/** One playlist in the website's open list, but only when it still has the name that belongs there. */
export function rowOf(video: string, list: string): { element: HTMLElement; on: boolean } | null {
  if (video !== current() || video !== known.video) return null;
  const at = known.items.findIndex(one => one.id === list);
  const element = rows()[at];
  if (!element || rows().length !== known.items.length) return null;
  return (element.getAttribute('aria-label') ?? '').startsWith(known.items[at]!.title) ? { element, on: known.items[at]!.on } : null;
}

// The page may be hidden, and innerText is empty then.
const pressable = (label: RegExp) => [...document.querySelectorAll<HTMLElement>('button, [role=menuitem], ytm-menu-item')].find(one => label.test(one.getAttribute('aria-label') || (one.textContent ?? '').trim())) ?? null;

let pressed = { name: '', at: 0 };

export const saveControls = {
  /** Opens the website's list of playlists one step at a time, and says whether it is there. */
  saves: ({ id }: { id: string }) => {
    if (id !== current()) return { ready: false };
    if (rows().length && known.video === id) return { ready: true };
    // Each step takes the website a moment, and a second press would undo it.
    const save = pressable(/^save$/i);
    const step = save ?? pressable(/^more actions$/i);
    const name = save ? 'save' : 'menu';
    if (step && (pressed.name !== name && !(pressed.name === 'save' && Date.now() - pressed.at < 5000) || Date.now() - pressed.at > 5000)) {
      pressed = { name, at: Date.now() };
      step.click();
    }
    return { ready: false };
  },
  /** Puts that list away again. */
  savesDone: () => {
    pressed = { name: '', at: 0 };
    if (rows().length || location.hash === '#bottom-sheet') history.back();
    return { done: true };
  },
} satisfies Record<string, Control>;
