import { dialogAction, type Command, type Control } from '@moksha/page';
import { already, begin, previous, settled, type Check, type Mention } from './evidence.ts';
import { editableList, headNow, membershipNow, playlistChanged, savedLists, videoNow } from './fresh.ts';
import { allowed, go, here } from './browse.ts';
import { account, GUEST } from './identity.ts';
import { drawnControl, oneControl, underVideo } from './player.ts';
import { posting, postStatus, preparePost } from './post.ts';
import { playlistChooser, playlistOptions } from './playlistPicker.ts';
import { feedbackEffect } from './feedback.ts';
import { openVideoMenu, recommendation, rowIsCurrent, watchLaterAction } from './rows.ts';
import { all, find, isVideo, source } from './values.ts';
import { partOf, voteTarget } from './watch.ts';

/** Fields the host adds to every command, the account the app asked for, and the change: `effect` on `id`, from `now` to `to`. */
interface Call { target: string; submissionId: string; attemptId: string; owner: string; effect: string; id: string; now: string; to: string; video: string; page: string; entry: string; list: string; channel: string }

/** How the website shows one effect. Every part of it has to come from markup that was seen on the website and written down. */
interface Rule {
  /** The control whose own data names this target and this change. Null when there is none, or more than one. */
  control: (call: Call) => HTMLElement | null;
  /** What that control says about how it is now. Null when it does not say. */
  state: (control: HTMLElement, call: Call) => string | null;
  /** The question a press sends, and what it has to name. */
  kinds: (call: Call) => RegExp;
  mentions: (call: Call) => Mention[];
  /** Reads from YouTube whether the change is there, for when its answer does not say so itself. */
  check?: (call: Call) => Check;
}

const available = (button: HTMLElement) => !button.closest(':disabled, [aria-disabled=true], [inert], [aria-hidden=true]');
const pressed = (button: HTMLElement) => button.getAttribute('aria-pressed');
const reread = (call: Call) => async () =>
  account() === call.owner && await told(call.effect, call.id) === call.to && account() === call.owner;

/** Both halves must belong to the current player. A stale neighbour on the Shorts carousel cannot supply either half. */
function rating(call: Call) {
  const root = isVideo(call.id) && call.id === call.video && partOf(call.id);
  if (!root || !['like', 'dislike', 'none'].includes(call.to) || !['like', 'dislike', 'none'].includes(call.now)) return null;
  const half = (kind: string) => {
    const tag = kind + '-button-view-model';
    const button = oneControl([...root.querySelectorAll<HTMLElement>(tag + ' button')]);
    if (!button || !available(button) || !['true', 'false'].includes(pressed(button) ?? '')) return null;
    // Some renderers carry the video on the section, others repeat it in the button's own instructions.
    const endpoints = all(source(button.closest(tag)), 'likeEndpoint');
    return endpoints.every(one => one?.target?.videoId === call.id) ? button : null;
  };
  const like = half('like');
  const dislike = half('dislike');
  if (!like || !dislike || like === dislike || pressed(like) === 'true' && pressed(dislike) === 'true') return null;
  const state = pressed(like) === 'true' ? 'like' : pressed(dislike) === 'true' ? 'dislike' : 'none';
  return { state, button: (call.to === 'none' ? call.now : call.to) === 'like' ? like : dislike };
}

const HEADER = 'yt-page-header-view-model, page-header-view-model, ytm-c4-tabbed-header-renderer';
const SUBSCRIBE = 'yt-subscribe-button-view-model';

/** A handle or a display name is never enough to identify a channel. */
function subscription(call: Call) {
  const leaving = call.now === 'true' && call.to === 'false';
  if (!CHANNEL.test(call.id) || !leaving && (call.now !== 'false' || call.to !== 'true')) return null;
  const root = call.page ? location.pathname + location.search === call.page && oneControl([...document.querySelectorAll<HTMLElement>(HEADER)])
    : isVideo(call.video) && partOf(call.video);
  if (!root) return null;
  const model = oneControl([...root.querySelectorAll<HTMLElement>(SUBSCRIBE)].filter(one => source(one)?.channelId === call.id));
  const button = model && oneControl([...model.querySelectorAll<HTMLElement>('button')]);
  if (!button || !available(button)) return null;
  const data = source(model);
  if (leaving) {
    const endpoints = all(data, 'unsubscribeEndpoint');
    if (!endpoints.length || endpoints.some(e => e.channelIds?.length !== 1 || e.channelIds[0] !== call.id)) return null;
    const title = button.getAttribute('aria-label') || button.textContent || '';
    return /^(subscribed|unsubscribe)\b/i.test(title.trim()) && data.subscribed !== false ? button : null;
  }
  const joins = all(data, 'subscribeEndpoint');
  if (joins.some(one => one?.channelIds?.length !== 1 || one.channelIds[0] !== call.id)) return null;
  if (data.disableSubscribeButton === true || data.subscribed === true || pressed(button) === 'true') return null;
  const label = (button.getAttribute('aria-label') || button.textContent || '').trim();
  return /^subscribe\b/i.test(label) ? button : null;
}

/** The playlist header and its own enabled library button must agree on one playlist and direction. */
function libraryButton(call: Call) {
  if (!editableList(call.id) || call.id === 'WL' || call.page !== '/playlist?list=' + call.id || here() !== call.page ||
      !['true', 'false'].includes(call.now) || call.to !== String(call.now !== 'true')) return null;
  const header = oneControl([...document.querySelectorAll<HTMLElement>(HEADER)]);
  if (!header) return null;
  const lists = all(source(header), 'watchEndpoint').map(value => value?.playlistId).filter(Boolean);
  if (!lists.length || lists.some(id => id !== call.id)) return null;
  const toggles = [...header.querySelectorAll<HTMLElement>('yt-toggle-button-view-model')].filter(toggle => {
    const data = source(toggle);
    if (!/LIBRARY/.test(find(data?.defaultButtonViewModel, 'iconName') ?? '')) return false;
    const effects = all(data, 'likeEndpoint');
    return effects.length && effects.every(endpoint => endpoint?.target?.playlistId === call.id && !endpoint.target.videoId);
  });
  const model = oneControl(toggles);
  const button = model && oneControl([...model.querySelectorAll<HTMLElement>('button[aria-pressed]')]);
  return button && available(button) && pressed(button) === call.now ? button : null;
}

/** A generic Save button may select another playlist. Only press a single edit naming this exact resource. */
const listOf = (call: Call) => call.effect === 'later' ? 'WL' : call.list;

function playlistSource(call: Call) {
  if (call.page === 'watch:' + call.id) return call.video === call.id && isVideo(call.id) ? partOf(call.id) : null;
  return rowIsCurrent(call.page) ? document : null;
}

function playlistButton(call: Call) {
  const list = listOf(call);
  if (!isVideo(call.id) || !editableList(list) || !playlistSource(call)) return null;
  const removing = call.to === 'false' && call.now === 'true';
  if (removing) {
    if (call.page !== '/playlist?list=' + list || !call.entry || call.entry.length > 220) return null;
    const rows = [...document.querySelectorAll<HTMLElement>('ytm-playlist-video-renderer')];
    // The modal marks its background aria-hidden. Only the menu button receives input.
    const matching = rows.filter(row => row.isConnected && source(row)?.videoId === call.id && source(row)?.setVideoId === call.entry);
    if (matching.length !== 1) return null;
    const box = matching[0]!.getBoundingClientRect();
    if (box.width <= 0 || box.height <= 0) return null;
  } else if (call.now !== 'false' || call.to !== 'true' || call.entry) return null;
  const choices = [...document.querySelectorAll<HTMLElement>('ytm-thumbnail-overlay-toggle-button-renderer, yt-toggle-button-view-model, ytm-menu-service-item-renderer, yt-list-item-view-model')];
  const buttons: HTMLElement[] = removing ? [] : playlistOptions(call.id, list);
  for (const choice of choices) {
    if (!drawnControl(choice)) continue;
    const edits = all(source(choice), 'playlistEditEndpoint');
    if (edits.length !== 1 || edits[0]?.playlistId !== list || edits[0].actions?.length !== 1) continue;
    const edit = edits[0].actions[0];
    if (removing) {
      if (!choice.matches('ytm-menu-service-item-renderer') || edit?.action !== 'ACTION_REMOVE_VIDEO' || edit.setVideoId !== call.entry) continue;
    } else if (edit?.action !== 'ACTION_ADD_VIDEO' || edit.addedVideoId !== call.id) continue;
    const entry = choice.matches('ytm-menu-service-item-renderer, yt-list-item-view-model');
    const button = oneControl([...choice.querySelectorAll<HTMLElement>('button, [role=menuitem]'), ...(choice.matches('[role=menuitem]') ? [choice] : [])]);
    if (button && (pressed(button) === 'false' || entry && pressed(button) === null) && available(button)) buttons.push(button);
  }
  if (!removing && list === 'WL' && !buttons.length && call.page && !call.page.startsWith('watch:'))
    return watchLaterAction(call.page, call.id);
  return oneControl(buttons);
}

// Only use the active thread's own toggle and the operation supplied for its current direction.
function commentRating(call: Call) {
  const [video, id, extra] = call.id.split('/');
  if (extra !== undefined || video !== call.video || !id || !partOf(video) || !voteTarget(video, id)) return null;
  const row = oneControl([...document.querySelectorAll<HTMLElement>('ytm-comment-renderer')].filter(r => source(r)?.commentId === id));
  if (!row) return null;
  const pair = [...row.querySelectorAll<HTMLElement>('ytm-comment-action-buttons-renderer button[aria-pressed]')]
    .filter(b => b.closest('ytm-comment-renderer') === row && drawnControl(b) && available(b));
  const half = (re: RegExp) => oneControl(pair.filter(b => re.test(b.ariaLabel?.trim() ?? '')));
  const up = half(/^(like|unlike|remove like)\b/i);
  const down = half(/^(dislike|remove dislike)\b/i);
  if (!up || !down || ![up, down].every(b => /^(true|false)$/.test(pressed(b) ?? ''))) return null;
  const state = pressed(up) === 'true' ? 'like' : pressed(down) === 'true' ? 'dislike' : 'none';
  if (pressed(up) === 'true' && pressed(down) === 'true' || !['like','dislike','none'].includes(call.to)) return null;
  const kind = call.to === 'none' ? call.now : call.to;
  const button = kind === 'like' ? up : down;
  const toggle = source(row)?.actionButtons?.commentActionButtonsRenderer?.[kind+'Button']?.toggleButtonRenderer;
  const endpoint = pressed(button) === 'true' ? toggle?.toggledServiceEndpoint : toggle?.defaultServiceEndpoint;
  const action = endpoint?.performCommentActionEndpoint?.action;
  return typeof action === 'string' && action && toggle.isToggled === (pressed(button) === 'true') ? { button, state, action } : null;
}

const playlistRule: Rule = {
  control: call => underVideo(() => playlistButton(call)),
  state: (_, call) => call.entry ? 'true' : 'false',
  kinds: () => /^browse\/edit_playlist$/,
  mentions: call => call.entry ? [['playlistId', listOf(call)], ['setVideoId', call.entry], ['action', 'ACTION_REMOVE_VIDEO']]
    : [['playlistId', listOf(call)], ['addedVideoId', call.id], ['action', 'ACTION_ADD_VIDEO']],
  check: call => async () => account() === call.owner && await playlistChanged(listOf(call), call.id, call.entry) && account() === call.owner,
};

function validFeedback(call: Call) {
  if (!feedbackEffect(call.effect) || !isVideo(call.id) || call.entry || call.list ||
      call.now !== 'offered' || call.to !== 'sent') return false;
  if (call.effect === 'block' ? !CHANNEL.test(call.channel) : !!call.channel) return false;
  if (call.effect === 'forget') return call.page === '/feed/history';
  return call.page === '/' || location.pathname === '/watch' && isVideo(call.video) && call.video !== call.id && call.page === 'related:' + call.video;
}

const suggestion = (call: Call) => validFeedback(call)
  ? underVideo(() => recommendation(call.page, call.id, call.effect, call.channel)) : null;

const feedbackRule: Rule = {
  control: call => suggestion(call)?.button ?? null,
  state: () => 'offered',
  kinds: () => /^feedback$/,
  mentions: call => {
    const found = suggestion(call);
    return found ? [['feedbackTokens', found.token]] : [];
  },
};

const RULES: Record<string, Rule> = {
  hide: feedbackRule,
  block: feedbackRule,
  forget: feedbackRule,
  like: {
    control: call => underVideo(() => rating(call)?.button ?? null),
    state: (_, call) => underVideo(() => rating(call)?.state ?? null),
    kinds: call => call.to === 'like' ? /^like\/like$/ : call.to === 'dislike' ? /^like\/dislike$/ : /^like\/removelike$/,
    mentions: call => [['videoId', call.id]], check: reread,
  },
  commentVote: {
    control: call => underVideo(() => commentRating(call)?.button ?? null),
    state: (_, call) => underVideo(() => commentRating(call)?.state ?? null),
    kinds: () => /^comment\/perform_comment_action$/,
    mentions: call => [['actions', underVideo(() => commentRating(call)!.action)]],
  },
  subscribed: {
    control: call => underVideo(() => subscription(call)), state: (_, call) => call.now, kinds: call => call.to === 'true' ? /^subscription\/subscribe$/ : /^subscription\/unsubscribe$/,
    mentions: call => [['channelIds', call.id]], check: reread,
  },
  later: playlistRule,
  playlist: playlistRule,
  kept: {
    control: libraryButton, state: button => pressed(button),
    kinds: call => call.to === 'true' ? /^like\/like$/ : /^like\/removelike$/,
    mentions: call => [['playlistId', call.id]], check: reread,
  },
};

let marks = 0;
/** Names one element, so that the press goes to it and to nothing that looks the same. */
function locate(element: Element) {
  const mark = String(++marks);
  element.setAttribute('data-moksha', mark);
  return { css: `[data-moksha="${mark}"]` };
}

/** A one-time response belongs to the exact page and command that offered it. */
const plan = (kind: 'toggle' | 'home' | 'related' | 'history'): Command<any> => (_, call: Call) => {
  if (feedbackEffect(call.effect) !== (kind !== 'toggle') || (call.effect === 'forget') !== (kind === 'history') ||
      kind === 'home' && call.page !== '/' ||
      kind === 'related' && call.page !== 'related:' + call.video) throw new Error('The action belongs to another page');
  const rule = Object.hasOwn(RULES, call.effect) ? RULES[call.effect] : undefined;
  const target = call.effect === 'block' ? call.id + '.block.' + call.channel
    : call.effect === 'hide' ? call.id + '.hide'
    : call.effect === 'forget' ? call.id + '.forget'
    : call.effect === 'playlist' ? [call.id, call.list, call.entry].join('/')
    : call.effect === 'later' && call.entry ? call.id + ' ' + call.entry : call.id;
  if (!rule || target !== call.target || !call.owner || call.owner === GUEST || call.owner !== account()) throw new Error('This is done on the website itself');
  const found = rule.control(call);
  const state = found && rule.state(found, call);
  if (!found || state === null) throw new Error('The page does not say what this would change');
  if (state === call.to) return already(call);
  if (state !== call.now) throw new Error('It is not as the app showed it');
  const expected = rule.mentions(call);
  if (!expected.length) throw new Error('The page did not identify the action');
  const leaving = call.effect === 'subscribed' && call.to === 'false';
  const confirm = leaving ? dialogAction(document, 'Unsubscribe', dialog => {
    const ids = [dialog, ...dialog.querySelectorAll('ytm-confirm-dialog-renderer,ytm-button-renderer,button-view-model')]
      .flatMap(node => all(source(node), 'unsubscribeEndpoint'));
    return ids.length > 0 && ids.every(e => e.channelIds?.length === 1 && e.channelIds[0] === call.id);
  }) : null;
  return {
    // The hidden page is covered, so a press does not wait for the element to be in view.
    steps: [{ op: 'click' as const, target: locate(found), force: true, timeoutMs: 0 }, ...(confirm ? [{ ...confirm.step, force: true }] : [])],
    guard: (at: Element | null, completed: number) => {
      if (completed === 1 && confirm) return account() === call.owner &&
        (call.page ? here() === call.page : !!partOf(call.video)) && underVideo(() => confirm.accepts(at));
      if (at !== found || account() !== call.owner || rule.control(call) !== found || rule.state(found, call) !== call.now) return false;
      // An element can survive while its menu data changes. Match the same action again at input.
      const current = rule.mentions(call);
      if (current.length !== expected.length || current.some(([name, value], i) => name !== expected[i]![0] || value !== expected[i]![1])) return false;
      begin({ target: call.target, submissionId: call.submissionId, attemptId: call.attemptId, kinds: rule.kinds(call), mentions: expected, check: rule.check?.(call) });
      return true;
    },
    until: () => settled(call.submissionId),
    deadlineMs: 14_000,
  };
};

const gate = plan('toggle');
export const commands: Record<string, Command<any>> = {
  postComment: posting(locate),
  removeHistory: plan('history'),
  sendRecommendation: plan('home'), sendRelatedRecommendation: plan('related'),
  setCommentVote: gate, setLike: gate, setSubscribed: gate, setSaved: gate, setRelated: gate, setFollowing: gate, setKept: gate, setRow: gate,
};

/** A channel by its id. A handle can move to another channel, so nothing is read again by it. */
const CHANNEL = /^UC[\w-]{22}$/;
const VOTES: Record<string, string> = { LIKE: 'like', DISLIKE: 'dislike', INDIFFERENT: 'none' };
const side = (state: unknown) => state === 'on' ? 'true' : state === 'off' ? 'false' : '';

/** How something is now, as YouTube says when it is asked once more. Empty when it does not say, or answers about something else. */
async function told(effect: string, id: string): Promise<string> {
  if (effect === 'like' && isVideo(id)) return VOTES[(await videoNow(id))?.like] ?? '';
  if (effect === 'subscribed' && CHANNEL.test(id)) {
    const head = await headNow(`/channel/${id}`);
    return head?.id === id ? side(head.state) : '';
  }
  if (effect === 'kept' && /^[\w-]{2,80}$/.test(id)) {
    const head = await headNow(`/playlist?list=${id}`);
    return head?.id === id ? side(head.state) : '';
  }
  throw new Error('This cannot be read');
}

/** The answers, by the turn they were asked in. */
const looks = new Map<string, string>();

export const commandControls = {
  postStatus,
  preparePost,
  /** A channel card sometimes omits its current subscription. Check its canonical header without moving the page. */
  checkSubscription: async ({ owner, id }: { owner: string; id: string }) => {
    if (!owner || owner === GUEST || owner !== account() || !CHANNEL.test(id)) return {};
    const state = await told('subscribed', id);
    return owner === account() && state ? { state } : {};
  },
  /** A cached card can outlive its page. Restore only the covered browse page and leave playback alone. */
  showActionPage: (call: Call) => {
    if (!call.owner || call.owner === GUEST || call.owner !== account() || !allowed(call.page)) return { available: false };
    const supported = feedbackEffect(call.effect) ? validFeedback(call)
      : call.effect === 'later' || call.effect === 'playlist' ? isVideo(call.id) && editableList(listOf(call))
      : call.effect === 'kept' ? editableList(call.id) && call.id !== 'WL' && call.page === '/playlist?list=' + call.id
      : call.effect === 'subscribed' && CHANNEL.test(call.id);
    if (!supported) return { available: false };
    if (here() !== call.page) go(call.page);
    return { available: here() === call.page };
  },
  /** Only the overflow button can be opened here. A second call must never close the same menu. */
  showVideoMenu: (call: Call) => {
    if (!call.owner || call.owner === GUEST || call.owner !== account()) return { opened: false };
    if (feedbackEffect(call.effect)) return { opened: validFeedback(call) &&
      (!!suggestion(call) || openVideoMenu(call.page, call.id, '')) };
    if (!['later', 'playlist'].includes(call.effect)) return { opened: false };
    if (call.page === 'watch:' + call.id) return { opened: !!playlistSource(call) };
    return { opened: !!underVideo(() => playlistButton(call)) || openVideoMenu(call.page, call.id, call.entry) };
  },
  /** Called only while preparing a confirmed addition. The actual edit still runs through the command guard. */
  showPlaylistChoices: (call: Call) => underVideo(() => {
    if (!call.owner || call.owner === GUEST || call.owner !== account() || !isVideo(call.id) ||
        !['later', 'playlist'].includes(call.effect) || !editableList(listOf(call)) ||
        call.now !== 'false' || call.to !== 'true' || call.entry) return { opened: false };
    const scope = playlistSource(call);
    if (!scope || playlistButton(call)) return { opened: false };
    const chooser = playlistChooser(call.id, scope);
    chooser?.click();
    return { opened: !!chooser };
  }),
  savedLists: async ({ owner }: { owner: string }) => {
    if (!owner || owner === GUEST || account() !== owner) return {};
    const result = await savedLists();
    return result && account() === owner ? result : {};
  },
  membership: async (call: Call) => {
    if (!call.owner || call.owner === GUEST || account() !== call.owner || !isVideo(call.id)) return {};
    const result = await membershipNow(listOf(call), call.id, call.entry);
    return account() === call.owner ? result : {};
  },
  readyChange: (call: Call) => {
    const rule = Object.hasOwn(RULES, call.effect) ? RULES[call.effect] : undefined;
    if (!rule || !call.owner || call.owner === GUEST || call.owner !== account()) return { ready: false };
    const button = rule.control(call);
    return { ready: !!button && rule.state(button, call) === call.now };
  },
  /** Reads how something is after the person was on the website. Each new [turn] asks YouTube once. */
  look: ({ effect, id, turn }: { effect: string; id: string; turn: string }) => {
    if (!looks.has(turn)) {
      looks.set(turn, '');
      if (looks.size > 20) looks.delete(looks.keys().next().value!);
      told(effect, id).then(said => { if (looks.has(turn)) looks.set(turn, said); }, () => { /* The app stops waiting and leaves it unknown. */ });
    }
    return { said: looks.get(turn) ?? '' };
  },
  /** The website moves inside its page when a menu closes, and that can hide the receipt of a write that was carried out. */
  previous: ({ owner, id, attempt, target }: { owner: string; id: string; attempt: string; target: string }) =>
    owner && owner !== GUEST && owner === account() ? previous(id, attempt, target) : {},
} satisfies Record<string, Control>;
