import { feedbackChoice } from './feedback.ts';
import { publicationClock } from './publication.ts';
import { all, endsOf, find, isVideo, picture, rich, seconds, target, text, trim, type Json } from './values.ts';

/** One row of a list. `key` is unique within its list. */
export interface Row { key: string; kind: string; data: Json }
export interface Page { rows: Row[]; more: boolean; chips: Json[]; head: Json | null; tabs: Json[]; searchFilters: Json[] }

const verified = (node: Json) => {
  const raw = JSON.stringify(node ?? '');
  return raw.includes('STYLE_TYPE_VERIFIED') || raw.includes('CHECK_CIRCLE_FILLED');
};

const handleOf = (endpoint: Json) => {
  const browse = (endpoint?.innertubeCommand ?? endpoint)?.browseEndpoint;
  return browse ? { channel: browse.browseId, handle: browse.canonicalBaseUrl } : {};
};

/** The channel behind a byline, with its page. */
const byline = (value: Json) => ({ by: text(value), ...handleOf(value?.runs?.[0]?.navigationEndpoint) });

function overlay(overlays: Json) {
  const raw = JSON.stringify(overlays ?? '');
  return {
    live: /"style":"LIVE"|STYLE_LIVE|BADGE_STYLE_LIVE|THUMBNAIL_OVERLAY_BADGE_STYLE_LIVE/.test(raw),
    upcoming: /"style":"UPCOMING"/.test(raw),
    seen: find(overlays, 'percentDurationWatched') ?? find(overlays, 'startPercent') ?? 0,
  };
}

/** What YouTube offers for a video in this list: what it does, and the name of its menu entry. */
function acts(menu: Json, video: string): [string, string][] {
  return [...all(menu, 'menuServiceItemRenderer'), ...all(menu, 'listItemViewModel')].flatMap((it): [string, string][] => {
    const name = text(it.text ?? it.title), icon = String(it.icon?.iconType ?? find(it.leadingImage, 'imageName') ?? '');
    const edits = all(it, 'playlistEditEndpoint');
    const edit = edits.length === 1 ? edits[0] : null;
    const action = edit?.actions?.length === 1 ? edit.actions[0] : null;
    if (action?.action === 'ACTION_ADD_VIDEO' && action.addedVideoId === video) {
      if (edit.playlistId === 'WL') return [['later', name]];
      if (/^PL[\w-]{1,78}$/.test(edit.playlistId)) return [['save:' + edit.playlistId, name]];
    }
    const act = icon === 'ADD_TO_WATCH_LATER' ? 'later' : icon === 'DELETE'
      ? find(it, 'playlistEditEndpoint') ? 'take' : find(it, 'feedbackEndpoint') ? 'forget' : ''
      : feedbackChoice(it)?.effect;
    return act && name ? [[act, name]] : [];
  });
}

/** Only an animated thumbnail supplied for this video can play while browsing. */
export function previewFor(id: string, item: Json): string {
  if (!isVideo(id) || !item) return '';
  const animation = find(item, 'movingThumbnailRenderer')?.movingThumbnailDetails;
  const address = picture(animation, 480);
  if (!address) return '';
  try {
    const url = new URL(address);
    if (url.protocol !== 'https:' || url.username || url.password || url.port || !/^i[1-4]?\.ytimg\.com$/.test(url.hostname)) return '';
    return url.pathname.startsWith('/an_webp/' + id + '/') && url.pathname.endsWith('.webp') ? url.href : '';
  } catch { return ''; }
}

function classicVideo(it: Json): Json | null {
  if (!isVideo(it?.videoId)) return null;
  const state = overlay(it.thumbnailOverlays);
  const badge = overlay(it.badges);
  return trim({
    id: it.videoId,
    preview: previewFor(it.videoId, it.richThumbnail),
    title: text(it.headline ?? it.title),
    image: picture(it.thumbnail, 480),
    ...byline(it.shortBylineText ?? it.longBylineText ?? it.bylineText),
    avatar: picture(it.channelThumbnail?.channelThumbnailWithLinkRenderer?.thumbnail ?? it.channelThumbnail, 88),
    length: text(it.lengthText),
    views: text(it.shortViewCountText ?? it.viewCountText),
    age: text(it.publishedTimeText),
    meta: it.metadataText ? text(it.metadataText) : '',
    live: state.live || badge.live,
    upcoming: !!it.upcomingEventData || state.upcoming,
    startsAt: Number(it.upcomingEventData?.startTime ?? 0) || undefined,
    seen: state.seen || (it.isWatched ? 100 : undefined),
    verified: verified(it.ownerBadges),
    unavailable: it.isPlayable === false,
    acts: acts(it.menu, it.videoId),
    note: (it.badges ?? []).map((badge: Json) => badge?.metadataBadgeRenderer?.label).filter((label: Json) => label && !/^live$/i.test(label)).join(' · '),
  });
}

/** The newer shape, which one renderer uses for videos, playlists, channels and mixes. */
function lockup(it: Json): Row | null {
  const id: string = it.contentId ?? '';
  const about = it.metadata?.lockupMetadataViewModel;
  if (!id || !about) return null;
  const lines: string[][] = (about.metadata?.contentMetadataViewModel?.metadataRows ?? [])
    .map((row: Json) => (row.metadataParts ?? []).map((part: Json) => text(part.text ?? part)).filter(Boolean));
  const thumb = it.contentImage?.thumbnailViewModel ?? it.contentImage?.collectionThumbnailViewModel?.primaryThumbnail?.thumbnailViewModel;
  const badges = all(thumb?.overlays, 'thumbnailBadgeViewModel').map(badge => ({ text: text(badge.text), style: String(badge.badgeStyle ?? '') }));
  const avatar = about.image?.decoratedAvatarViewModel;
  const owner = handleOf(avatar?.rendererContext?.commandContext?.onTap);
  const link = find(about.metadata, 'browseEndpoint');
  const who = (owner as Json).channel ? owner : link?.browseId?.startsWith('UC') ? { channel: link.browseId, handle: link.canonicalBaseUrl } : {};
  const common = { title: text(about.title), image: picture(thumb?.image, 480) };
  // Live streams and others have types of their own, and all of them have a video's id.
  if (isVideo(id) && it.contentType !== 'LOCKUP_CONTENT_TYPE_PLAYLIST') {
    const live = badges.some(badge => /LIVE/.test(badge.style) || /^live$/i.test(badge.text));
    // The channel comes first, unless the page is already the channel's own.
    const facts = lines.flat();
    const named = facts.length > 2 || !!(who as Json).channel;
    const last = named ? facts.slice(1) : facts;
    return { key: id, kind: 'video', data: trim({
      id, ...common, preview: previewFor(id, it.richThumbnail ?? thumb?.movingThumbnail), by: named ? facts[0] : '', ...who,
      avatar: picture(avatar?.avatar?.avatarViewModel?.image, 88),
      length: badges.find(badge => /^[\d:.]+$/.test(badge.text))?.text,
      views: last[0], age: last[1],
      live, seen: find(thumb?.overlays, 'startPercent') || undefined, verified: verified(about.metadata), acts: acts(about.menuButton, id),
    }) };
  }
  const watch = find(it.rendererContext, 'watchEndpoint');
  return { key: id, kind: 'playlist', data: trim({
    id, ...common, count: badges.map(badge => badge.text).find(label => /\d|mix/i.test(label)), lines: lines.map(line => line.join(' · ')).filter(line => !/^view full playlist$/i.test(line)).slice(0, 3),
    ...who, first: watch?.videoId, mix: id.startsWith('RD'),
  }) };
}

function short(it: Json): Json | null {
  const id = find(it.onTap, 'reelWatchEndpoint')?.videoId ?? it.videoId;
  if (!isVideo(id)) return null;
  const shown = it.overlayMetadata ?? {};
  return trim({
    id, title: text(shown.primaryText) || text(it.headline) || String(it.accessibilityText ?? '').replace(/, [^,]* [-–—] play Short$/i, ''),
    ...byline(it.shortBylineText ?? it.longBylineText ?? it.bylineText),
    views: text(shown.secondaryText) || text(shown.secondRow) || text(it.viewCountText),
    image: picture(it.thumbnailViewModel?.thumbnailViewModel?.image ?? it.thumbnailViewModel?.image ?? it.thumbnail, 320),
  });
}

function channel(it: Json): Row | null {
  if (!it.channelId) return null;
  const count = text(it.videoCountText), other = text(it.subscriberCountText);
  const button = it.subscribeButton?.subscribeButtonRenderer;
  const state = button?.channelId && button.channelId !== it.channelId ? undefined : button?.subscribed;
  const handle = [count, other].find(line => line.startsWith('@')) ?? '';
  return { key: it.channelId, kind: 'channel', data: trim({
    id: it.channelId, name: text(it.displayName ?? it.title), avatar: picture(it.thumbnail, 176),
    path: it.navigationEndpoint?.browseEndpoint?.canonicalBaseUrl || `/channel/${it.channelId}`,
    handle, subscribers: [count, other].find(line => line && !line.startsWith('@')),
    // Keep an explicit "off" through trim. A missing button only means we need a fresh read.
    state: onOff(state), verified: verified(it.ownerBadges),
  }) };
}

function post(it: Json): Row | null {
  if (!it.postId) return null;
  const extra = it.backstageAttachment ?? {};
  const images = extra.backstageImageRenderer ? [extra.backstageImageRenderer] : (extra.postMultiImageRenderer?.images ?? []).map((image: Json) => image.backstageImageRenderer);
  const poll = extra.pollRenderer;
  const video = extra.videoRenderer ?? extra.compactVideoRenderer ?? extra.videoWithContextRenderer;
  return { key: it.postId, kind: 'post', data: trim({
    id: it.postId, by: text(it.authorText), avatar: picture(it.authorThumbnail, 88), ...handleOf(it.authorEndpoint),
    body: rich(it.contentText, 4000), age: text(it.publishedTimeText), likes: text(it.voteCount), vote: it.voteStatus,
    images: images.map((image: Json) => picture(image?.image, 1080)).filter(Boolean),
    poll: poll ? trim({ total: text(poll.totalVotes), choices: (poll.choices ?? []).map((choice: Json) => trim({ text: text(choice.text), share: text(choice.votePercentage), chosen: choice.selected, image: picture(choice.image, 320) })) }) : null,
    video: video ? classicVideo(video) : null,
    comments: text(find(it.actionButtons, 'replyButton')?.buttonRenderer?.text),
    // Said on purpose, so that a post nobody could tell is not taken for one that everybody may read.
    members: !!it.sponsorsOnlyBadge, open: !it.sponsorsOnlyBadge,
  }) };
}

// Only the author's own badge can vouch for the author. A check alone can
// also mean a selected option, and other badges describe memberships.
function verifiedCommentAuthor(badges: Json): boolean {
  const badge = badges?.authorCommentBadgeRenderer ?? badges?.metadataBadgeRenderer;
  if (!badge) return false;
  if (badge.style) return badge.style === 'BADGE_STYLE_TYPE_VERIFIED';
  const label = badge.iconTooltip ?? badge.tooltip ?? badge.accessibility?.accessibilityData?.label ?? badge.label;
  return badge.icon?.iconType === 'CHECK_CIRCLE_FILLED' && text(label).trim().toLowerCase() === 'verified';
}

export function comment(it: Json, thread: Json = {}): Row | null {
  if (!it?.commentId) return null;
  const replies = thread.replies?.commentRepliesRenderer;
  const by = text(it.authorText);
  return { key: it.commentId, kind: 'comment', data: trim({
    id: it.commentId, by, avatar: picture(it.authorThumbnail, 88), ...handleOf(it.authorEndpoint),
    body: rich(it.contentText, 6000), age: text(it.publishedTimeText), likes: text(it.voteCount), vote: it.voteStatus === 'INDIFFERENT' ? '' : it.voteStatus,
    replies: replies ? it.replyCount || Number(/\d+/.exec(text(it.repliesCount))?.[0] ?? 0) : 0,
    owner: it.authorIsChannelOwner, pinned: text(it.pinnedCommentBadge?.pinnedCommentBadgeRenderer?.label),
    canRate: !!it.actionButtons?.commentActionButtonsRenderer?.likeButton?.toggleButtonRenderer &&
      !!it.actionButtons.commentActionButtonsRenderer.dislikeButton?.toggleButtonRenderer,
    hearted: !!it.actionButtons?.commentActionButtonsRenderer?.creatorHeart,
    verifiedAuthor: !!by.trim() && verifiedCommentAuthor(it.authorCommentBadge),
    // Moderators can remove other people's comments. Only an edit option signals authorship.
    mine: !!find(it.actionMenu, 'updateCommentDialogEndpoint') || all(it.actionMenu, 'iconType').includes('EDIT'),
  }) };
}

function playlist(it: Json): Row | null {
  if (!it.playlistId) return null;
  return { key: it.playlistId, kind: 'playlist', data: trim({
    id: it.playlistId, title: text(it.title), image: picture(it.thumbnail ?? it.thumbnailRenderer?.playlistVideoThumbnailRenderer?.thumbnail, 480),
    count: text(it.videoCountShortText) || text(it.videoCountText), lines: [text(it.shortBylineText), text(it.publishedTimeText)].filter(Boolean),
    first: it.navigationEndpoint?.watchEndpoint?.videoId,
  }) };
}

/** One line of the bell. What it leads to can be a video, a comment under it or a post. */
function notice(it: Json): Row | null {
  const words = text(it.shortMessage);
  const path = target(it.navigationEndpoint);
  if (!words) return null;
  return { key: `notice ${it.notificationId ?? `${path} ${words}`}`, kind: 'notice', data: trim({
    text: words, age: text(it.sentTimeText), avatar: picture(it.thumbnail, 88), image: picture(it.videoThumbnail, 320), path, fresh: it.read === false,
  }) };
}

const VIDEOS = new Set(['videoWithContextRenderer', 'compactVideoRenderer', 'videoCardRenderer', 'videoRenderer', 'gridVideoRenderer', 'playlistVideoRenderer', 'playlistPanelVideoRenderer']);
const SHELVES = new Set(['shelfRenderer', 'richShelfRenderer', 'reelShelfRenderer', 'gridShelfViewModel', 'horizontalShelfViewModel', 'horizontalCardListRenderer', 'verticalListRenderer', 'itemSectionRenderer', 'expandedShelfContentsRenderer', 'multiPageMenuNotificationSectionRenderer']);
/** Parts of a page that say nothing about the rows beside them. */
const SKIP = new Set(['menu', 'header', 'frameworkUpdates', 'trackingParams', 'responseContext', 'commandContext', 'onTap', 'navigationEndpoint', 'subMenu', 'actionMenu', 'engagementPanels', 'richThumbnail', 'inlinePlaybackEndpoint', 'metadata']);

class Reader {
  rows: Row[] = [];
  more = false;
  private seen = new Map<string, number>();
  private readonly published?: ReturnType<typeof publicationClock>;

  constructor(published?: ReturnType<typeof publicationClock>) { this.published = published; }

  private video(row: Row | null, item: Json) {
    if (this.published && row?.kind === 'video' && !row.data.upcoming) {
      const at = this.published(item, row.data.age ?? '');
      if (at !== undefined) row.data.publishedAtMs = at;
    }
    this.push(row);
  }

  push(row: Row | null) {
    if (!row) return;
    const count = this.seen.get(row.key) ?? 0;
    this.seen.set(row.key, count + 1);
    if (!count) this.rows.push(row);
  }

  walk(node: Json, inside = 0) {
    if (!node || typeof node !== 'object' || inside > 24) return;
    if (Array.isArray(node)) { for (const part of node) this.walk(part, inside + 1); return; }
    for (const [name, value] of Object.entries<Json>(node)) if (value && typeof value === 'object' && !SKIP.has(name)) this.one(name, value, inside + 1);
  }

  private one(name: string, it: Json, inside: number) {
    if (VIDEOS.has(name)) {
      const video = classicVideo(it);
      if (video && it.setVideoId) video.entry = it.setVideoId;
      return this.video(video && { key: it.setVideoId ? `${video.id} ${it.setVideoId}` : video.id, kind: 'video', data: video }, it);
    }
    switch (name) {
      case 'lockupViewModel': return this.video(lockup(it), it);
      case 'shortsLockupViewModel': case 'reelItemRenderer': { const found = short(it); return this.push(found && { key: `s ${found.id}`, kind: 'short', data: found }); }
      case 'compactChannelRenderer': case 'channelRenderer': return this.push(channel(it));
      case 'channelListItemRenderer': return this.push(channel(it));
      case 'compactPlaylistRenderer': case 'playlistRenderer': case 'compactRadioRenderer': case 'compactStationRenderer': return this.push(playlist(it));
      case 'backstagePostRenderer': case 'sharedPostRenderer': return this.push(post(it.originalPost?.backstagePostRenderer ?? it));
      case 'commentThreadRenderer': return this.push(comment(it.comment?.commentRenderer, it));
      case 'commentRenderer': return this.push(comment(it));
      case 'notificationRenderer': return this.push(notice(it));
      case 'continuationItemRenderer': this.more = true; return;
      // YouTube also uses this name for reading the same rows again.
      case 'continuations': this.more ||= Array.isArray(it) && it.some(one => !one?.reloadContinuationData); return;
      case 'messageRenderer': return this.push({ key: `note ${this.rows.length}`, kind: 'note', data: trim({ title: text(it.text), text: text(it.subtext?.messageSubtextRenderer?.text) }) });
      case 'backgroundPromoRenderer': return this.push({ key: `note ${this.rows.length}`, kind: 'note', data: trim({ title: text(it.title), text: text(it.bodyText), unclear: unclear(it.ctaButton?.buttonRenderer) }) });
      case 'feedNudgeRenderer': return this.push({ key: `note ${this.rows.length}`, kind: 'note', data: trim({ title: text(it.title), text: text(it.subtitle) }) });
    }
    if (SHELVES.has(name)) return this.shelf(name, it, inside);
    this.walk(it, inside);
  }

  /** A titled group. Shorts and side-scrolling groups become one row; the rest stay rows under a heading. */
  private shelf(name: string, it: Json, inside: number) {
    const inner = new Reader(this.published);
    inner.walk(it, inside);
    if (!inner.rows.length) { this.more ||= inner.more; return; }
    const head = it.header ?? {};
    const about = find(head, 'sectionHeaderViewModel') ?? find(head, 'richListHeaderRenderer') ??
      find(head, 'itemSectionHeaderRenderer') ?? find(head, 'multiPageMenuNotificationSectionHeaderRenderer') ?? it;
    const title = text(about.headline) || text(about.title) || text(it.title);
    const to = target(it.endpoint) || target(about.endpoint) || target(about.navigationEndpoint) || (about === it ? '' : target(find(about, 'onTap')));
    const allShort = inner.rows.every(row => row.kind === 'short');
    const aside = allShort && inner.rows.length > 1 || name === 'horizontalShelfViewModel' || name === 'horizontalCardListRenderer' || !!it.content?.horizontalListRenderer;
    const id = title || `${name} ${inner.rows[0]!.key}`;
    if (aside) this.push({ key: `shelf ${id}`, kind: allShort ? 'shorts' : 'strip', data: trim({ title, path: allShort && to.startsWith('/shorts/') ? '' : to, items: inner.rows.slice(0, 30).map(row => ({ kind: row.kind, ...row.data })) }) });
    else {
      if (title) this.push({ key: `head ${id}`, kind: 'head', data: trim({ title, path: to }) });
      for (const row of inner.rows) this.push(row);
    }
    if (!aside) this.more ||= inner.more;
  }
}

/**
 * A button that names no destination. YouTube uses one to read a list again that has grown too old, but it may do
 * anything, so it is never pressed. The app only says that there is one.
 */
const unclear = (button: Json) => {
  const to = button?.navigationEndpoint ?? button?.command ?? button?.serviceEndpoint;
  return !!button && !to?.signInEndpoint && !target(to);
};

const chips = (data: Json): Json[] => {
  const bar = find(data, 'feedFilterChipBarRenderer') ?? find(data, 'chipBarViewModel') ?? find(data, 'relatedChipCloudRenderer') ?? find(data, 'chipCloudRenderer');
  if (!bar) return [];
  const old = all(bar, 'chipCloudChipRenderer').map(chip => {
    // The first one on Home is no filter. It holds links to other parts of YouTube.
    const drawer = find(chip.navigationEndpoint, 'moreDrawerViewModel');
    if (!drawer) return { text: text(chip.text), on: chip.isSelected === true };
    return { text: text(chip.text), on: false, links: all(drawer, 'navigationItemViewModel').map(link => ({ title: text(link.text), path: all(link.onTap, 'innertubeCommand').map(target).find(Boolean) })).filter(link => link.title && link.path) };
  });
  const now = all(bar, 'chipViewModel').map(chip => ({ text: text(chip.text), on: chip.selected === true }));
  return [...old, ...now].filter(chip => chip.text).slice(0, 30);
};

/** A state that has to be told from one that YouTube did not send. */
const onOff = (value: unknown) => value === true ? 'on' : value === false ? 'off' : '';

/** The key of a state names its channel, wrapped in base64. */
const namesChannel = (key: unknown, channel: unknown) => {
  if (typeof key !== 'string' || typeof channel !== 'string' || !channel) return false;
  try { return atob(decodeURIComponent(key).replace(/-/g, '+').replace(/_/g, '/')).includes(channel); } catch { return false; }
};

/** Whether the account follows the channel of this button. An answer can hold the state of other channels too, so one that is not tied to the button counts as not sent. */
function follows(data: Json, button: Json, channel?: string) {
  const one = button?.subscribeButtonViewModel ?? button;
  if (!one || channel && one.channelId && one.channelId !== channel) return {};
  const key = one.stateEntityStoreKey;
  const states = all(data.frameworkUpdates, 'subscriptionStateEntity')
    .filter(state => key ? state?.key === key : namesChannel(state?.key, one.channelId));
  const answers = [...states.map(state => state.subscribed), one.subscribed].filter(v => typeof v === 'boolean');
  if (!answers.length || !answers.every(value => value === answers[0])) return {};
  return { subscribed: answers[0], state: onOff(answers[0]) };
}

export function pageHead(data: Json): Json | null {
  const list = find(data.header, 'playlistHeaderRenderer');
  if (list) return trim({
    kind: 'playlist', id: list.playlistId, title: text(list.title), count: text(list.numVideosText), privacy: String(list.privacy ?? '').toLowerCase(),
    editable: list.isEditable, by: text(list.ownerText), ...handleOf(list.ownerEndpoint), text: text(list.descriptionText), image: picture(find(list, 'heroPlaylistThumbnailRenderer')?.thumbnail, 720),
  });
  const page = find(data.header, 'pageHeaderViewModel');
  const about = data.metadata?.channelMetadataRenderer;
  // Some tabs carry only the channel metadata. Do not infer subscription actions.
  if (!page) {
    if (!/^UC[\w-]+$/.test(about?.externalId ?? '') || !text(about.title)) return null;
    return trim({ kind: 'channel', id: about.externalId, title: text(about.title), avatar: picture(about.avatar, 176) });
  }
  const lines: string[] = (page.metadata?.contentMetadataViewModel?.metadataRows ?? []).flatMap((row: Json) => (row.metadataParts ?? []).map((part: Json) => text(part.text))).filter(Boolean);
  // Public playlists have the same kind of header as channels.
  const plays = all(page.actions, 'watchEndpoint').find(one => one.playlistId)?.playlistId;
  if (plays && !about?.externalId) {
    const maker = find(page.metadata, 'avatarStackViewModel')?.text;
    const keep = all(page.actions, 'toggleButtonViewModel').find(one => /LIBRARY/.test(find(one.defaultButtonViewModel, 'iconName') ?? ''));
    return trim({
      kind: 'playlist', id: plays, title: text(page.title?.dynamicTextViewModel?.text) || text(find(page.title, 'text')), by: text(maker), ...handleOf(find(maker, 'innertubeCommand')),
      count: lines.join(' · '), text: text(find(page.description, 'description')), image: picture(find(page.heroImage, 'image'), 720), keepable: !!keep, state: onOff(keep?.isToggled),
    });
  }
  // A sound has the picture of the Short it came from, and its maker beside that.
  const cover = find(page.image, 'contentPreviewImageViewModel')?.image;
  if (cover && !about) {
    const maker = find(page.metadata, 'avatarStackViewModel')?.text;
    return trim({ kind: 'sound', title: text(page.title?.dynamicTextViewModel?.text) || text(find(page.title, 'text')), by: text(maker), ...handleOf(find(maker, 'innertubeCommand')), count: lines.join(' · '), image: picture(cover, 480) });
  }
  const banner = find(page.banner, 'image') ?? page.banner?.imageBannerViewModel?.image;
  let path = '';
  if (about?.vanityChannelUrl) {
    try { path = new URL(about.vanityChannelUrl, 'https://m.youtube.com').pathname; }
    catch { /* A malformed vanity link does not invalidate a channel ID. */ }
  }
  return trim({
    kind: about ? 'channel' : 'page', id: about?.externalId, title: text(page.title?.dynamicTextViewModel?.text) || text(find(page.title, 'text')) || text(about?.title),
    avatar: picture(find(page.image, 'avatarViewModel')?.image, 176), banner: picture(banner, 1080), handle: lines.find(line => line.startsWith('@')),
    lines: lines.filter(line => !line.startsWith('@')), text: about?.description ? String(about.description).slice(0, 4000) : text(find(page.description, 'description')),
    path, link: text(page.attribution?.attributionViewModel?.text).trim(), links: text(page.attribution?.attributionViewModel?.suffix).trim(),
    about: find(page.description, 'continuationCommand')?.token, join: all(page.actions, 'buttonViewModel').some(one => /^join$/i.test(one?.title ?? '')),
    subscribable: !!find(page.actions, 'subscribeButtonViewModel'), ...follows(data, find(page.actions, 'subscribeButtonViewModel'), about?.externalId), verified: verified(page.title),
  });
}

/** The links, totals and dates of a channel, as its About panel says them. */
export function readAbout(data: Json): Json | null {
  const about = find(data, 'aboutChannelViewModel');
  if (!about) return null;
  const links = all(about.links, 'channelExternalLinkViewModel').map(one => trim({ title: text(one.title), shown: text(one.link), path: target(one.link?.commandRuns?.[0]?.onTap) })).filter(one => one.shown && one.path);
  return trim({ text: typeof about.description === 'string' ? about.description.slice(0, 6000) : text(about.description), links: links.slice(0, 20), subscribers: text(about.subscriberCountText), videos: text(about.videoCountText), views: text(about.viewCountText), joined: text(about.joinedDateText), country: text(about.country) });
}

/** Use the page's own search links. The filter data is opaque and can change between queries. */
export function searchFilters(header: Json): Json[] {
  const options: Json[] = [];
  const seen = new Set<string>();
  for (const group of all(header, 'searchFilterGroupRenderer')) {
    const category = text(group?.title).trim().slice(0, 80);
    if (!category || !Array.isArray(group.filters)) continue;
    for (const item of group.filters) {
      const filter = item?.searchFilterRenderer;
      const label = text(filter?.label).trim().slice(0, 80);
      const address = filter?.navigationEndpoint?.commandMetadata?.webCommandMetadata?.url;
      if (!label || typeof address !== 'string' || !address.startsWith('/results?') || address.length > 2000) continue;
      const url = new URL(address, 'https://m.youtube.com');
      if (!url.searchParams.get('search_query') || url.searchParams.getAll('search_query').length !== 1 ||
          url.searchParams.getAll('sp').length > 1 || [...url.searchParams.keys()].some(name => !['sp', 'search_query'].includes(name))) continue;
      const key = category + ' ' + label;
      if (seen.has(key)) continue;
      seen.add(key);
      options.push({ title: category + ' · ' + label, path: url.pathname + url.search, selected: filter.status === 'FILTER_STATUS_SELECTED' });
      if (options.length >= 50) return options;
    }
  }
  return options;
}

// Only a direct channel address and an explicit response can signal an unavailable page.
// Empty tabs and missing metadata alone are normal.
export function unavailableChannel(path: string, status: number, data?: Json): Page | null {
  if (!/^\/(?:@[^/?#]+|(?:channel|user|c)\/[^/?#]+)(?:\/(?:videos|shorts|streams|playlists|community|posts|podcasts|featured|about))?\/?$/.test(path.split(/[?#]/)[0]!)) return null;
  if (status !== 404 && status !== 410) {
    if (status !== 200 || data?.metadata?.channelMetadataRenderer || !Array.isArray(data?.alerts)) return null;
    const reported = data.alerts.some((item: Json) => {
      const alert = item?.alertRenderer;
      return alert?.type === 'ERROR' && /^This channel (?:does not exist|is not available|is unavailable)\.?$/i.test(text(alert.text).trim());
    });
    if (!reported) return null;
  }
  return { head: { kind: 'missingChannel' }, rows: [], tabs: [], chips: [], searchFilters: [], more: false };
}

/** What a search was read as, when that is not what was typed. */
function corrected(contents: Json): Json | null {
  const shown = find(contents, 'showingResultsForRenderer') ?? find(contents, 'didYouMeanRenderer');
  const guess = text(shown?.correctedQuery);
  if (!guess) return null;
  const typed = text(shown.originalQuery), path = target(shown.originalQueryEndpoint);
  return trim({ kind: 'search', guess, ...typed && path && { typed, path } });
}

/** Reads a first page, or a reply that adds to one. */
export function readPage(data: Json, path = ''): Page {
  const publications = path === '/feed/subscriptions'
    ? publicationClock(Date.now(), globalThis.document?.documentElement?.lang || globalThis.navigator?.language || 'en')
    : undefined;
  const reader = new Reader(publications);
  const added = [...(data.onResponseReceivedActions ?? []), ...(data.onResponseReceivedEndpoints ?? []), ...(data.onResponseReceivedCommands ?? [])]
    .flatMap((action: Json) => action.appendContinuationItemsAction?.continuationItems ?? action.reloadContinuationItemsCommand?.continuationItems ?? []);
  let tabs: Json[] = [];
  if (added.length) reader.walk(added);
  else {
    const found = data.contents?.singleColumnBrowseResultsRenderer?.tabs;
    if (found) {
      tabs = found.map((tab: Json) => tab.tabRenderer).filter(Boolean).map((tab: Json) => trim({ title: text(tab.title), path: target(tab.endpoint), on: tab.selected === true })).filter((tab: Json) => tab.title && tab.path && !tab.path.endsWith('/search'));
      const chosen = found.find((tab: Json) => tab.tabRenderer?.selected) ?? found[0];
      reader.walk(chosen?.tabRenderer?.content);
    } else reader.walk(data.contents ?? data.continuationContents);
  }
  return { rows: reader.rows, more: reader.more, chips: chips(data), head: path.startsWith('/post/') ? { kind: 'post' } : pageHead(data) ?? corrected(data.contents), tabs, searchFilters: searchFilters(data.header) };
}

/** Keep only a single sound destination explicitly offered on this Short. */
function shortSound(overlay: Json): string {
  const found = new Set<string>();
  for (const item of all(overlay, 'webCommandMetadata')) {
    if (typeof item?.url !== 'string' || !item.url.includes('/source/')) continue;
    try {
      const url = new URL(item.url, 'https://m.youtube.com');
      if (!['https://m.youtube.com', 'https://www.youtube.com', 'https://youtube.com'].includes(url.origin)
          || url.username || url.password || !/^\/source\/[\w-]{11}\/shorts\/?$/.test(url.pathname)) continue;
      found.add(url.pathname.replace(/\/$/, ''));
    } catch { /* No usable link. */ }
  }
  return found.size === 1 ? [...found][0]! : '';
}

/** What the website shows over a Short. */
export function readShort(data: Json): Json | null {
  const over = data?.overlay?.reelPlayerOverlayRenderer;
  const like = over?.doubleTapLikeButton?.likeButtonRenderer ?? over?.likeButton?.likeButtonRenderer;
  const id = like?.target?.videoId;
  if (!isVideo(id)) return null;
  const bar = find(over, 'reelChannelBarViewModel') ?? {};
  const follow = find(bar, 'subscribeButtonViewModel')?.subscribeButtonViewModel ?? find(bar, 'subscribeButtonViewModel') ?? {};
  const said = all(over, 'buttonViewModel').find(one => one.accessibilityId === 'id.reel_comment_button') ?? {};
  const head = find(data.engagementPanels, 'videoDescriptionHeaderRenderer') ?? {};
  const search = all(over, 'shortsSuggestedActionViewModel').map(one => find(one, 'searchEndpoint')?.query).find(one => typeof one === 'string');
  const whole = find(find(over, 'reelMultiFormatLinkViewModel'), 'watchEndpoint')?.videoId;
  const { channel, handle } = handleOf(find(bar.channelName, 'onTap') ?? find(bar, 'onTap')) as Json;
  return {
    id, sound: shortSound(over), soundImage: picture(find(over, 'pivotButtonViewModel')?.thumbnail, 160), search, whole: isVideo(whole) ? whole : undefined, views: text(head.views), date: text(head.publishDate), title: text(find(over, 'shortsVideoTitleViewModel')?.text), likes: text(like.likeCountText), like: find(over, 'likeStatusEntity')?.likeStatus ?? like.likeStatus,
    owner: trim({ name: text(bar.channelName), channel: follow.channelId ?? channel, handle: handle?.replace(/\/shorts$/, ''), avatar: picture(find(bar.decoratedAvatarViewModel, 'image'), 88), ...follows(data, follow) }),
    comments: /\d/.test(said.title ?? '') || /^view .*comment/i.test(said.accessibilityText ?? ''), commentCount: /\d/.test(said.title ?? '') ? said.title : undefined,
  };
}

/** Everything around one video that is not its playback. */
export function readWatch(data: Json, video = ''): Json | null {
  const results = data?.contents?.singleColumnWatchNextResults;
  if (!results) return null;
  const main = results.results?.results?.contents ?? [];
  const about = find(main, 'videoMetadataViewModel');
  const line = find(about, 'videoSubtitleViewModel') ?? {};
  const bar = find(main, 'channelBarHeaderViewModel') ?? {};
  const owner = find(main, 'compactChannelBarViewModel') ?? {};
  const like = line.likeStatusEntity?.likeStatus ?? find(main, 'likeStatusEntity')?.likeStatus ?? '';
  const panel = (data.engagementPanels ?? []).map((one: Json) => one.engagementPanelSectionListRenderer).filter(Boolean);
  const described = panel.find((one: Json) => /description/.test(one.panelIdentifier ?? one.targetId ?? ''));
  const head = find(described, 'videoDescriptionHeaderRenderer') ?? {};
  const body = find(described, 'attributedDescriptionBodyText') ?? find(described, 'descriptionBodyText');
  const author = handleOf(bar.onTap ?? owner.onTap ?? head.channelNavigationEndpoint) as Json;
  const subscription = find(main, 'subscribeButtonViewModel');
  const likes = line[like === 'LIKE' ? 'likeCountIfLiked' : 'likeCountIfIndifferent']?.likeCount;
  // The website has two ways to lead to the comments, and gives each video one of them.
  const entry = all(main, 'carouselTitleViewModel').find(one => /COMMENT/.test(one.teaserType ?? ''));
  const teaser = find(main, 'commentsEntryPointTeaserViewModel');
  const header = find(main, 'commentsEntryPointHeaderRenderer');
  const count = text(header?.commentCount) || text(teaser?.commentCount) || text(entry?.subtitle);
  const chapters = all(panel, 'macroMarkersListItemRenderer').flatMap(item => {
    const title = text(item?.title);
    const watch = find(item?.onTap, 'watchEndpoint');
    const at = seconds(find(item?.onTap, 'startTimeSeconds'));
    if (!title || at === undefined || watch?.videoId && watch.videoId !== video) return [];
    return [trim({ title, time: text(item.timeDescription), at, image: picture(item.thumbnail, 320) })];
  });
  const unique = new Set<string>();
  const list = results.playlist?.playlist;
  return {
    about: trim({
      title: text(about?.title) || text(head.title), views: text(line.viewCount) || text(head.views), age: text(line.date) || text(head.publishDate), date: text(head.publishDate),
      likes: text(likes), likedCount: text(line.likeCountIfLiked?.likeCount), neutralCount: text(line.likeCountIfIndifferent?.likeCount),
      like, text: body ? rich(body, 5000) : undefined,
      owner: trim({
        name: text(bar.title) || text(head.channel), ...author, avatar: picture(find(bar.avatar ?? bar.image, 'image') ?? bar.avatar, 176) || picture(head.channelThumbnail, 176),
        subscribers: text(bar.subtitle), verified: verified(bar.title), ...follows(data, subscription, author.channel),
      }),
      // Some videos, such as those made for children, cannot be talked about. YouTube says why in place of the comments.
      closed: text(find(main, 'commentsEntryPointMessageViewModel')?.messageText).replace(/\s*Learn more\.?$/, '').slice(0, 200),
      comments: !!entry || !!teaser || !!header || JSON.stringify(main).includes('entry-point'), commentCount: count.slice(0, 20), remark: text(teaser?.teaserText).replace(/\s+/g, ' ').trim().slice(0, 200), live: line.videoType ? /LIVE/.test(line.videoType) : !!results.conversationBar, chat: !!find(results.conversationBar, 'liveChatRenderer') || !!data.contents?.singleColumnWatchNextResults?.conversationBar,
      transcript: panel.some((one: Json) => /transcript/.test(one.panelIdentifier ?? one.targetId ?? '')),
      chapters: chapters.filter(item => !unique.has(`${item.at}`) && unique.add(`${item.at}`)).slice(0, 80),
      next: find(data.playerOverlays, 'autoplay')?.playerOverlayAutoplayRenderer?.videoId,
    }),
    related: (() => {
      const reader = new Reader();
      // Shorts and what is watched next can each be a section of their own.
      const sections = main.filter((part: Json) => /related-items/.test(JSON.stringify(part?.itemSectionRenderer?.sectionIdentifier ?? part?.itemSectionRenderer?.targetId ?? '')));
      const own = sections.length ? sections : main.filter((part: Json) => !part?.slimVideoMetadataSectionRenderer);
      reader.walk(own);
      return { rows: reader.rows, more: reader.more, chips: chips(main), ends: endsOf(own) };
    })(),
    list: list ? trim({ title: text(list.title), id: list.playlistId, at: list.currentIndex, items: all(list.contents, 'playlistPanelVideoRenderer').map(classicVideo).filter(Boolean).slice(0, 100) }) : null,
  };
}
