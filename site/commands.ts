import type { Command, Control } from '@moksha/page';
import { already, begin, carried, settled, type Check, type Mention } from './evidence.ts';
import { followed, keeping, membership, titleOf } from './browse.ts';
import { headNow, videoNow } from './fresh.ts';
import { current } from './player.ts';
import { entryOf, tokenOf, type Choice } from './rows.ts';
import { rowOf } from './saves.ts';
import { source } from './values.ts';
import { makerOf, partOf } from './watch.ts';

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

/** Null when the button does not say. That is never taken for off. */
const pressed = (element: Element | null) => ({ true: true, false: false } as Record<string, boolean>)[element?.getAttribute('aria-pressed') ?? ''] ?? null;

/** The hidden page is covered, so a press does not wait for the element to be in view. */
const click = (target: { css: string }, timeoutMs = 0) => ({ op: 'click' as const, target, force: true, timeoutMs });

/** `check` reads from YouTube whether the change is there, for when its answer does not say so itself. */
function once(call: Call, find: Finder, kinds: RegExp, mentions: Mention[], check?: Check) {
  const element = find();
  if (!element) throw new Error('The button is not on the page');
  return {
    steps: [click(locate(element))],
    guard: (now: Element | null) => {
      if (!now || find() !== now) return false;
      begin({ target: call.target, submissionId: call.submissionId, attemptId: call.attemptId, kinds, mentions, check });
      return true;
    },
    until: () => settled(call.submissionId),
    deadlineMs: 14_000,
  };
}

const CONFIRM = 'button[aria-label="Unsubscribe"]';
/** The website asks before it leaves a channel, and this answers it. Both presses need the same channel to be open still, and the question has to name it. */
const leaving = (call: Call & { channel: string }, find: Finder, same: () => boolean, name: string, check: Check) => ({
  steps: [click(locate(find()!)), click({ css: CONFIRM }, 4_000)],
  guard: (now: Element | null, completed: number) => {
    if (!now || !same()) return false;
    if (completed === 0) return find() === now;
    const asks = [...document.querySelectorAll(CONFIRM)].filter(laidOut);
    if (asks.length !== 1 || asks[0] !== now) return false;
    // A Short knows its channel only by its handle, which the question does not use.
    if (!name.startsWith('@') && !(name && now.closest('dialog, dialog-layout')?.textContent?.includes(`${name}?`))) return false;
    begin({ target: call.target, submissionId: call.submissionId, attemptId: call.attemptId, kinds: /^subscription\/unsubscribe$/, mentions: [['channelIds', call.channel]], check });
    return true;
  },
  until: () => settled(call.submissionId),
  deadlineMs: 14_000,
});

/** The one button of a kind in the open video's own part of the page. */
const own = (part: Element | null, css: string) => {
  const all = [...part?.querySelectorAll<HTMLElement>(css) ?? []].filter(laidOut);
  return all.length === 1 ? all[0]! : null;
};
const likeButton = (id: string) => own(partOf(id), 'like-button-view-model button');
const dislikeButton = (id: string) => own(partOf(id), 'dislike-button-view-model button');
/** How the account rates the open video. Null unless both buttons say so and agree. */
const taste = (id: string) => {
  const [like, dislike] = [pressed(likeButton(id)), pressed(dislikeButton(id))];
  return like === null || dislike === null || like && dislike ? null : like ? 'like' : dislike ? 'dislike' : 'none';
};

/** Two channels can have one name, so the button has to be drawn for this channel's id. */
const follow = (id: string, channel: string, label: RegExp) => {
  const found = own(partOf(id), 'yt-subscribe-button-view-model button');
  return found && channel && source(found.closest('yt-subscribe-button-view-model'))?.channelId === channel && label.test(found.getAttribute('aria-label') || (found.textContent ?? '').trim()) ? found : null;
};
const join = (id: string, channel: string) => follow(id, channel, /^subscribe\b/i);
const leave = (id: string, channel: string) => follow(id, channel, /^(unsubscribe|subscribed)\b/i);

export const commandControls = {
  /** YouTube shows a video before its buttons are there, and a press has to wait for them. */
  able: ({ id, channel }: { id: string; channel?: string }) => ({ ready: !!(channel ? join(id, channel) ?? leave(id, channel) : taste(id)) }),
  /** The website moves inside its page when a menu closes, and that can hide the receipt of a write that was carried out. */
  carried: ({ id }: { id: string }) => ({ done: carried(id) }),
} satisfies Record<string, Control>;

/** Presses an entry in the menu of a video in a list. `entry` is the video's own place in the playlist. */
const chooseEntry: Command<any> = (_, args: Call & Choice & { list: string }) => {
  const find = () => entryOf(args);
  const edits = args.act === 'later' || args.act === 'take';
  return once(args, find, edits ? /^browse\/edit_playlist$/ : /^feedback$/,
    edits ? [['playlistId', args.list], args.act === 'later' ? ['addedVideoId', args.id] : ['setVideoId', args.entry]] : [['feedbackTokens', tokenOf(args)]]);
};

export const commands: Record<string, Command<any>> = {
  /** `to` is `like`, `dislike` or `none`. */
  setLike: (_, args: Call & { id: string; to: string }) => {
    if (current() !== args.id) throw new Error('Another video is open');
    const now = taste(args.id);
    if (!now) throw new Error('The rating is not known');
    if (now === args.to) return already(args);
    const target = args.to === 'like' || args.to === 'none' && now === 'like' ? likeButton : dislikeButton;
    const kinds = args.to === 'like' ? /^like\/like$/ : args.to === 'dislike' ? /^like\/dislike$/ : /^like\/removelike$/;
    return once(args, () => taste(args.id) === now ? target(args.id) : null, kinds, [['videoId', args.id]], async () => {
      const now = await videoNow(args.id);
      return !!now && ({ LIKE: 'like', DISLIKE: 'dislike', INDIFFERENT: 'none' } as Record<string, string>)[now.like] === args.to;
    });
  },

  /** Puts the open video in a playlist or takes it out, in the website's own list of playlists. */
  setSaved: (_, args: Call & { id: string; list: string; on: boolean }) => {
    const row = rowOf(args.id, args.list);
    if (!row) throw new Error('The playlist is not on the page');
    if (row.on === null) throw new Error('The page does not say whether the video is there');
    if (row.on === args.on) return already(args);
    if (!args.on && row.fixed) throw new Error('This part of the website only adds');
    const find = () => { const now = rowOf(args.id, args.list); return now?.on === !args.on ? now.element : null; };
    return once(args, find, /^browse\/edit_playlist$/, [['playlistId', args.list], [args.on ? 'addedVideoId' : 'removedVideoId', args.id]]);
  },

  /** The same from the channel's own page. There the button of a followed channel opens a menu. */
  setFollowing: (_, args: Call & { channel: string; on: boolean; path: string }) => {
    const here = () => membership(args.path, args.channel);
    const follows = followed(args.path, args.channel);
    if (follows === null) throw new Error('The button is not on the page');
    if (follows === args.on) return already(args);
    const check = async () => { const head = await headNow(args.path); return head?.id === args.channel && head.state === (args.on ? 'on' : 'off'); };
    if (args.on) return once(args, here, /^subscription\/subscribe$/, [['channelIds', args.channel]], check);
    // The button may look different while its menu is open.
    return leaving(args, here, () => !!here(), titleOf(args.path), check);
  },

  /** Keeps somebody's playlist in the library, or takes it out. */
  setKept: (_, args: Call & { list: string; on: boolean; path: string }) => {
    const here = () => keeping(args.path, args.list);
    const found = here();
    if (!found) throw new Error('The button is not on the page');
    const now = pressed(found);
    if (now === null) throw new Error('The page does not say whether the playlist is kept');
    if (now === args.on) return already(args);
    return once(args, () => pressed(here()) === now ? here() : null, args.on ? /^like\/like$/ : /^like\/removelike$/, [['playlistId', args.list]],
      async () => { const head = await headNow(args.path); return head?.id === args.list && head.state === (args.on ? 'on' : 'off'); });
  },

  setRow: chooseEntry,
  setRelated: chooseEntry,

  /** Leaving a channel asks once more on the website. The app has asked already, so this answers it. */
  setSubscribed: (_, args: Call & { id: string; channel: string; on: boolean }) => {
    const same = () => !!partOf(args.id) && !!follow(args.id, args.channel, /./);
    if (!same()) throw new Error('Another video is open');
    const [joins, leaves] = [() => join(args.id, args.channel), () => leave(args.id, args.channel)];
    if (args.on ? leaves() : joins()) return already(args);
    const check = async () => { const by = (await videoNow(args.id))?.owner; return by?.channel === args.channel && by.state === (args.on ? 'on' : 'off'); };
    if (args.on) return once(args, joins, /^subscription\/subscribe$/, [['channelIds', args.channel]], check);
    if (!leaves()) throw new Error('The button is not on the page');
    return leaving(args, leaves, same, makerOf(args.id), check);
  },
};
