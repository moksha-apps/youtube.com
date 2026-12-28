import type { Control } from '@moksha/page';
import { GUEST, ownerId } from './identity.ts';
import type { Answer } from './network.ts';
import { current } from './player.ts';
import { info } from './store.ts';
import { all, source, text, type Json } from './values.ts';

/** `fixed` is a list this part of the website can only add to: its row asks for the same thing again when the video is in there already. */
/** `exact` means that its row on the page says by itself which playlist and which video it is about. Only such a row is ever pressed. */
interface Saved { id: string; title: string; privacy: string; on: boolean | null; fixed: boolean; exact?: boolean }
const idOf = (value: unknown) => typeof value === 'string' && /^[\w-]{2,80}$/.test(value) ? value : '';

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
    id: idOf(adds.playlistId), title: text(row.title), privacy: text(row.subtitle).toUpperCase(),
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
      id: idOf(one.playlistId), title: text(one.title), privacy: String(one.privacy ?? ''), on: ({ ALL: true, NONE: false } as Record<string, boolean>)[one.containsSelectedVideos] ?? null, fixed: true,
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

/** What a row says by itself: its playlist, what a press on it can do with the video, and whether the video is there. */
function ownOf(row: HTMLElement, video: string) {
  for (let at: Element | null = row; at && at !== document.body; at = at.parentElement) {
    const data = source(at);
    const edits = all(data, 'playlistEditEndpoint');
    if (!edits.length) continue;
    const list = idOf(edits[0].playlistId);
    // Data of more than one playlist belongs to the whole list, and not to this row.
    if (!list || edits.some(edit => edit.playlistId !== list) || idOf(data.playlistId ?? list) !== list) return null;
    const does = (key: string) => edits.some(edit => edit.actions?.length === 1 && edit.actions[0][key] === video);
    const shown = /, (not )?selected$/i.exec(row.getAttribute('aria-label') ?? '');
    const told = ({ ALL: true, NONE: false } as Record<string, boolean>)[data.containsSelectedVideos];
    return { list, adds: does('addedVideoId'), removes: does('removedVideoId'), on: shown ? !shown[1] : told ?? null };
  }
  return null;
}

/** The one row that says it is this playlist, for this video, and that a press does what is wanted. Its name and its place in the list prove nothing. */
export function rowOf(video: string, list: string, on?: boolean): { element: HTMLElement; on: boolean | null; fixed: boolean } | null {
  if (!list || video !== current() || video !== known.video || closing) return null;
  const items = known.items.filter(one => one.id === list);
  const found = rows().map(element => ({ element, own: ownOf(element, video) })).filter(one => one.own?.list === list);
  if (items.length !== 1 || found.length !== 1) return null;
  const { element, own } = found[0]!;
  const item = items[0]!;
  if (on === undefined ? !own!.adds && !own!.removes : on ? !own!.adds : !own!.removes) return null;
  // What the row says and what YouTube answered have to agree.
  return { element, on: own!.on === item.on ? item.on : null, fixed: item.fixed };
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
    if (rows().length) {
      if (known.video !== id || rows().length < known.items.length && Date.now() - pressed.at < 4000) return { ready: false };
      known.items = known.items.map(one => ({ ...one, exact: typeof rowOf(id, one.id)?.on === 'boolean' }));
      tell();
      return { ready: true };
    }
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
