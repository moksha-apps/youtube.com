import type { Command, Control } from '@moksha/page';
import { already, begin, carried, settled } from './evidence.ts';
import { keeping, membership } from './browse.ts';
import { current } from './player.ts';
import { entryOf } from './rows.ts';
import { rowOf } from './saves.ts';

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

function once(call: Call, find: Finder, kinds: RegExp, ...mentions: string[]) {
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

/** The website asks before it leaves a channel, and this answers it. */
const leaving = (call: Call & { channel: string }, button: Element) => ({
  steps: [click(locate(button)), click({ css: 'button[aria-label="Unsubscribe"]' }, 4_000)],
  guard: (_: Element | null, completed: number) => {
    if (completed === 1) begin({ target: call.target, submissionId: call.submissionId, attemptId: call.attemptId, kinds: /^subscription\/unsubscribe$/, mentions: [call.channel] });
    return true;
  },
  until: () => settled(call.submissionId),
  deadlineMs: 14_000,
});

const LIKE = /^like this video/i;
const DISLIKE = /^dislike this video/i;
/** A Short's button says only how many like it once it is pressed. */
const likeButton = () => button(LIKE) ?? [...document.querySelectorAll<HTMLElement>('reel-action-bar-view-model like-button-view-model button')].find(laidOut) ?? null;

const join = () => button(/^subscribe to /i);
const leave = () => button(/^unsubscribe from /i);

export const commandControls = {
  /** YouTube shows a video before its buttons are there, and a press has to wait for them. */
  able: ({ id, what }: { id: string; what: string }) => ({ ready: (!id || current() === id) && !!(what === 'like' ? likeButton() : join() ?? leave()) }),
  /** The website moves inside its page when a menu closes, and that can hide the receipt of a write that was carried out. */
  carried: ({ target }: { target: string }) => ({ done: carried(target) }),
} satisfies Record<string, Control>;

/** Presses an entry in the menu of a video in a list. [mention] is what the request has to name. */
const chooseEntry: Command<any> = (_, args: Call & { id: string; act: string; text: string; mention: string }) => {
  const find = () => entryOf(args.id, args.text);
  const edits = args.act === 'later' || args.act === 'take';
  return once(args, find, edits ? /^browse\/edit_playlist$/ : /^feedback$/, ...edits ? [args.mention] : []);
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
    return once(args, () => current() === args.id ? target() : null, kinds, args.id);
  },

  /** Puts the open video in a playlist or takes it out, in the website's own list of playlists. */
  setSaved: (_, args: Call & { id: string; list: string; on: boolean }) => {
    const row = rowOf(args.id, args.list);
    if (!row) throw new Error('The playlist is not on the page');
    if (row.on === args.on) return already(args);
    return once(args, () => rowOf(args.id, args.list)?.element ?? null, /^browse\/edit_playlist$/, args.list, args.id);
  },

  /** The same from the channel's own page. There the button of a followed channel opens a menu. */
  setFollowing: (_, args: Call & { channel: string; on: boolean; path: string }) => {
    const here = () => location.pathname + location.search === args.path ? membership() : null;
    const found = here();
    if (!found) throw new Error('The button is not on the page');
    const follows = !/^subscribe\b/i.test(found.getAttribute('aria-label') || (found.textContent ?? '').trim());
    if (follows === args.on) return already(args);
    if (args.on) return once(args, here, /^subscription\/subscribe$/, args.channel);
    return leaving(args, found);
  },

  /** Keeps somebody's playlist in the library, or takes it out. */
  setKept: (_, args: Call & { list: string; on: boolean; path: string }) => {
    const here = () => location.pathname + location.search === args.path ? keeping() : null;
    const found = here();
    if (!found) throw new Error('The button is not on the page');
    if (pressed(found) === args.on) return already(args);
    return once(args, here, args.on ? /^like\/like$/ : /^like\/removelike$/, args.list);
  },

  setRow: chooseEntry,
  setRelated: chooseEntry,

  /** Leaving a channel asks once more on the website. The app has asked already, so this answers it. */
  setSubscribed: (_, args: Call & { channel: string; on: boolean }) => {
    const found = leave();
    if (args.on ? found : join()) return already(args);
    if (args.on) return once(args, join, /^subscription\/subscribe$/, args.channel);
    if (!found) throw new Error('The button is not on the page');
    return leaving(args, found);
  },
};
