import type { Control } from '@moksha/page';
import { GUEST, ownerId } from './identity.ts';
import type { Answer } from './network.ts';
import { current } from './player.ts';
import { info } from './store.ts';
import { all, text, type Json } from './values.ts';

/** `fixed` is a list this part of the website can only add to: its row asks for the same thing again when the video is in there already. */
interface Saved { id: string; title: string; privacy: string; on: boolean | null; fixed: boolean }

/** The playlists of the open video, in the order of the website's own list. */
let known: { video: string; items: Saved[] } = { video: '', items: [] };
const tell = () => info(`saves:${known.video}`, { items: known.items });

/** One playlist of the list a Short opens. Its two sides carry the change that a press on each would make. */
function shortRow(one: Json, video: string): Saved[] {
  const edits = all(one, 'playlistEditEndpoint');
  const adds = edits.find(edit => (edit.actions as Json[] | undefined)?.some(act => act.addedVideoId === video));
  const row = all(one.defaultListItem, 'listItemViewModel')[0];
  if (!adds || !row) return [];
  return [{
    id: String(adds.playlistId), title: text(row.title), privacy: text(row.subtitle).toUpperCase(),
    on: typeof one.initialState?.isToggled === 'boolean' ? one.initialState.isToggled : null, fixed: false,
  }];
}

/** YouTube's answer when its list of playlists opens, or when the video goes in or out of one. */
export function saves({ kind, status, body, asked, sentAt }: Answer) {
  const video = current();
  if (!video || !body || status !== 200 || ownerId() === GUEST) return;
  // Only the list that this press opened counts, for the video it was opened for.
  if (kind !== 'browse/edit_playlist' && !(pressed.name === 'save' && pressed.video === video && sentAt >= pressed.at)) return;
  if (kind === 'playlist/get_add_to_playlist') {
    if (!JSON.stringify(asked ?? '').includes(video)) return;
    known = { video, items: all(body.contents, 'playlistAddToOptionRenderer').map(one => ({
      id: String(one.playlistId), title: text(one.title), privacy: String(one.privacy ?? ''), on: ({ ALL: true, NONE: false } as Record<string, boolean>)[one.containsSelectedVideos] ?? null, fixed: true,
    })).slice(0, 200) };
    tell();
  } else if (kind === 'get_panel') {
    const items = all(body.content, 'toggleableListItemViewModel').flatMap(one => shortRow(one, video));
    if (!items.length) return;
    known = { video, items: items.slice(0, 200) };
    tell();
  } else if (kind === 'browse/edit_playlist' && known.video === video && body.status === 'STATUS_SUCCEEDED') {
    const list = known.items.find(one => one.id === asked?.playlistId);
    const act = (asked?.actions as Json[] | undefined)?.find(one => (one.addedVideoId ?? one.removedVideoId) === video);
    if (!list || !act) return;
    list.on = !!act.addedVideoId;
    tell();
  }
}

// A video's list and a Short's list are drawn differently. The menu before a Short's list uses the same rows, without a state.
const rows = () => [...document.querySelectorAll<HTMLElement>('button.playlist-add-to-option, bottom-sheet-container yt-list-item-view-model button')]
  .filter(one => one.matches('.playlist-add-to-option') || /, (not )?selected$/i.test(one.getAttribute('aria-label') ?? ''));

/** One playlist in the website's open list. Every row has to have the name that belongs there, and its own name only once. */
export function rowOf(video: string, list: string): { element: HTMLElement; on: boolean | null; fixed: boolean } | null {
  if (video !== current() || video !== known.video || closing) return null;
  const drawn = rows();
  const said = drawn.map(one => one.getAttribute('aria-label') ?? '');
  const { items } = known;
  const at = items.findIndex(one => one.id === list);
  const item = items[at];
  if (!item?.title || drawn.length !== items.length || !items.every((one, index) => said[index]!.startsWith(one.title))) return null;
  if (items.filter(one => one.title === item.title).length !== 1) return null;
  const shown = /, (not )?selected$/i.exec(said[at]!);
  // What the row shows and what YouTube answered have to agree.
  return { element: drawn[at]!, on: shown && item.on !== !shown[1] ? null : item.on, fixed: item.fixed };
}

// The page may be hidden, and innerText is empty then.
const pressable = (label: RegExp) => [...document.querySelectorAll<HTMLElement>('button, [role=menuitem], ytm-menu-item')].find(one => label.test(one.getAttribute('aria-label') || (one.textContent ?? '').trim())) ?? null;

let pressed = { name: '', at: 0, video: '' };
/** When the website was last asked to close its list. 0 once it has. */
let closing = 0;

const open = () => rows().length > 0 || location.hash === '#bottom-sheet';
/** True once nothing of the list is left. The website takes a moment, and going back twice would leave the page. */
function shut() {
  if (!open()) { closing = 0; return true; }
  if (!closing || location.hash === '#bottom-sheet' && Date.now() - closing > 3000) { closing = Date.now(); history.back(); }
  return false;
}

export const saveControls = {
  /** Opens the website's list of playlists one step at a time, and says whether it is there. `none` means that YouTube does not offer it for this video. */
  saves: ({ id }: { id: string }) => {
    if (id !== current()) return { ready: false };
    // A list from before may be for another video or no longer true, so it goes first.
    if ((closing || pressed.video !== id) && !shut()) return { ready: false };
    if (pressed.video !== id) { pressed = { name: '', at: 0, video: id }; known = { video: '', items: [] }; }
    if (rows().length) return { ready: known.video === id };
    // Each step takes the website a moment, and a second press would undo it.
    const save = pressable(/^save( to playlist)?$/i);
    if (!save && pressed.name === 'menu' && Date.now() - pressed.at > 700 && document.querySelector('bottom-sheet-container [role=menuitem]')) return { ready: false, none: true };
    const step = save ?? pressable(/^more actions$/i);
    const name = save ? 'save' : 'menu';
    if (step && (pressed.name !== name && !(pressed.name === 'save' && Date.now() - pressed.at < 5000) || Date.now() - pressed.at > 5000)) {
      pressed = { name, at: Date.now(), video: id };
      known = { video: '', items: [] };
      step.click();
    }
    return { ready: false };
  },
  /** Puts that list away again. Not `done` before it is gone, or while one that was just asked for has not opened yet. */
  savesDone: () => {
    if (!open() && pressed.name && Date.now() - pressed.at < 1500) return { done: false };
    if (!shut()) return { done: false };
    pressed = { name: '', at: 0, video: '' };
    known = { video: '', items: [] };
    return { done: true };
  },
} satisfies Record<string, Control>;
