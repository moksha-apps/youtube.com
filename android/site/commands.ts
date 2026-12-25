import type { Command, Control } from '@moksha/page';
import { already, begin, carried, settled, type Mention } from './evidence.ts';
import { keeping, membership } from './browse.ts';
import { current } from './player.ts';
import { entryOf } from './rows.ts';
import { rowOf } from './saves.ts';
import { channelOf } from './watch.ts';

/** Fields the host adds to every command, and the account the app asked for. */
interface Call { target: string; submissionId: string; attemptId: string; owner: string }
type Finder = () => HTMLElement | null;

let marks = 0;
/** Names one element, so that the press goes to it and to nothing that looks the same. */
export function locate(element: Element) {
  const mark = String(++marks);
  element.setAttribute('data-moksha', mark);
  return { css: `[data-moksha="${mark}"]` };
}

const laidOut = (element: Element) => { const box = element.getBoundingClientRect(); return box.width > 0 && box.height > 0; };
export const button = (label: RegExp, root: ParentNode = document) =>
  [...root.querySelectorAll<HTMLElement>('button[aria-label]')].find(one => label.test(one.getAttribute('aria-label')!) && laidOut(one)) ?? null;

const pressed = (element: Element | null) => element?.getAttribute('aria-pressed') === 'true';

/** The hidden page is covered, so a press does not wait for the element to be in view. */
const click = (target: { css: string }, timeoutMs = 0) => ({ op: 'click' as const, target, force: true, timeoutMs });

function once(call: Call, find: Finder, kinds: RegExp, ...mentions: Mention[]) {
  const element = find();
  if (!element) throw new Error('The button is not on the page');
  return {
    steps: [click(locate(element))],
    guard: (now: Element | null) => {
      if (!now || find() !== now) return false;
      begin({ target: call.target, submissionId: call.submissionId, attemptId: call.attemptId, kinds, mentions });
      return true;
    },
    until: () => settled(call.submissionId),
    deadlineMs: 14_000,
  };
}

const CONFIRM = 'button[aria-label="Unsubscribe"]';
/** The website asks before it leaves a channel, and this answers it. Both presses need the same channel to be open still. */
const leaving = (call: Call & { channel: string }, find: Finder, same: () => boolean) => ({
  steps: [click(locate(find()!)), click({ css: CONFIRM }, 4_000)],
  guard: (now: Element | null, completed: number) => {
    if (!now || !same()) return false;
    if (completed === 0) return find() === now;
    const asks = [...document.querySelectorAll(CONFIRM)].filter(laidOut);
    if (asks.length !== 1 || asks[0] !== now) return false;
    begin({ target: call.target, submissionId: call.submissionId, attemptId: call.attemptId, kinds: /^subscription\/unsubscribe$/, mentions: [['channelIds', call.channel]] });
    return true;
  },
  until: () => settled(call.submissionId),
  deadlineMs: 14_000,
});

const LIKE = /^like this video/i;
const DISLIKE = /^dislike this video/i;
/** A Short's button says only how many like it once it is pressed. */
const likeButton = () => button(LIKE) ?? [...document.querySelectorAll<HTMLElement>('reel-action-bar-view-model like-button-view-model button')].find(laidOut) ?? null;

/** Shorts keep the next ones on the page too, so of several buttons only the one in view belongs to the open video. */
function only(label: RegExp) {
  const all = [...document.querySelectorAll<HTMLElement>('button[aria-label]')].filter(one => label.test(one.getAttribute('aria-label')!) && laidOut(one));
  const seen = all.length < 2 ? all : all.filter(one => { const box = one.getBoundingClientRect(); return box.top < innerHeight && box.bottom > 0 && box.left < innerWidth && box.right > 0; });
  return seen.length === 1 ? seen[0]! : null;
}
const join = () => only(/^subscribe to /i);
const leave = () => only(/^unsubscribe from /i);

export const commandControls = {
  /** YouTube shows a video before its buttons are there, and a press has to wait for them. */
  able: ({ id, what }: { id: string; what: string }) => ({ ready: (!id || current() === id) && !!(what === 'like' ? likeButton() : channelOf(id) && (join() ?? leave())) }),
  /** The website moves inside its page when a menu closes, and that can hide the receipt of a write that was carried out. */
  carried: ({ id }: { id: string }) => ({ done: carried(id) }),
} satisfies Record<string, Control>;

/** Presses an entry in the menu of a video in a list. `entry` is the video's own place in the playlist. */
const chooseEntry: Command<any> = (_, args: Call & { id: string; act: string; text: string; entry: string; list: string }) => {
  const find = () => entryOf(args.id, args.text);
  const edits = args.act === 'later' || args.act === 'take';
  return once(args, find, edits ? /^browse\/edit_playlist$/ : /^feedback$/, 
    ...edits ? [['playlistId', args.list], args.act === 'later' ? ['addedVideoId', args.id] : args.entry ? ['setVideoId', args.entry] : ['removedVideoId', args.id]] as Mention[] : []);
};

export const commands: Record<string, Command<any>> = {
  /** `to` is `like`, `dislike` or `none`. */
  setLike: (_, args: Call & { id: string; to: string }) => {
    if (current() !== args.id) throw new Error('Another video is open');
    const like = likeButton(), dislike = button(DISLIKE);
    if (!like) throw new Error('The button is not on the page');
    const now = pressed(like) ? 'like' : pressed(dislike) ? 'dislike' : 'none';
    if (now === args.to) return already(args);
    const target = args.to === 'like' || args.to === 'none' && now === 'like' ? likeButton : () => button(DISLIKE);
    const kinds = args.to === 'like' ? /^like\/like$/ : args.to === 'dislike' ? /^like\/dislike$/ : /^like\/removelike$/;
    return once(args, () => current() === args.id ? target() : null, kinds, ['videoId', args.id]);
  },

  /** Puts the open video in a playlist or takes it out, in the website's own list of playlists. */
  setSaved: (_, args: Call & { id: string; list: string; on: boolean }) => {
    const row = rowOf(args.id, args.list);
    if (!row) throw new Error('The playlist is not on the page');
    if (row.on === args.on) return already(args);
    return once(args, () => rowOf(args.id, args.list)?.element ?? null, /^browse\/edit_playlist$/, ['playlistId', args.list], [args.on ? 'addedVideoId' : 'removedVideoId', args.id]);
  },

  /** The same from the channel's own page. There the button of a followed channel opens a menu. */
  setFollowing: (_, args: Call & { channel: string; on: boolean; path: string }) => {
    const here = () => location.pathname + location.search === args.path ? membership(args.path) : null;
    const found = here();
    if (!found) throw new Error('The button is not on the page');
    const follows = !/^subscribe\b/i.test(found.getAttribute('aria-label') || (found.textContent ?? '').trim());
    if (follows === args.on) return already(args);
    if (args.on) return once(args, here, /^subscription\/subscribe$/, ['channelIds', args.channel]);
    // The button may look different while its menu is open.
    return leaving(args, here, () => location.pathname + location.search === args.path);
  },

  /** Keeps somebody's playlist in the library, or takes it out. */
  setKept: (_, args: Call & { list: string; on: boolean; path: string }) => {
    const here = () => location.pathname + location.search === args.path ? keeping(args.path) : null;
    const found = here();
    if (!found) throw new Error('The button is not on the page');
    if (pressed(found) === args.on) return already(args);
    return once(args, here, args.on ? /^like\/like$/ : /^like\/removelike$/, ['playlistId', args.list]);
  },

  setRow: chooseEntry,
  setRelated: chooseEntry,

  /** Leaving a channel asks once more on the website. The app has asked already, so this answers it. */
  setSubscribed: (_, args: Call & { id: string; channel: string; on: boolean }) => {
    const same = () => current() === args.id && channelOf(args.id) === args.channel;
    if (!same()) throw new Error('Another video is open');
    const found = leave();
    if (args.on ? found : join()) return already(args);
    if (args.on) return once(args, () => same() ? join() : null, /^subscription\/subscribe$/, ['channelIds', args.channel]);
    if (!found) throw new Error('The button is not on the page');
    return leaving(args, leave, same);
  },
};
