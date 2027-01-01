import type { Control } from '@moksha/page';
import { allowed, here } from './browse.ts';
import { current, drawnControl, oneControl, underVideo } from './player.ts';
import { editableList } from './fresh.ts';
import { feedbackChoice, feedbackName } from './feedback.ts';
import { all, isVideo, listIn, source, text, type Json } from './values.ts';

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

const recommendationMenu = (row: Json) => row?.metadata?.lockupMetadataViewModel?.menuButton ?? row?.menu;

/** For a channel-wide choice the card, live row and its byline must agree on the channel ID. */
function byChannel(row: Json, channel: string) {
  if (!/^UC[\w-]{22}$/.test(channel)) return false;
  const about = row.metadata?.lockupMetadataViewModel;
  const sources = about ? [about.image?.decoratedAvatarViewModel?.rendererContext?.commandContext?.onTap, about.metadata]
    : [row.shortBylineText ?? row.longBylineText ?? row.bylineText];
  const authors = all(sources, 'browseEndpoint').map(one => one?.browseId).filter(id => /^UC/.test(id));
  return authors.length > 0 && authors.every(id => id === channel);
}

/** An open menu can make its own card aria-hidden. The card must still be attached and unique. */
function menuOwner(path: string, id: string) {
  if (!isVideo(id) || !rowIsCurrent(path)) return null;
  const rows = [...document.querySelectorAll<HTMLElement>(ROWS)].filter(row => {
    if (!row.isConnected) return false;
    const box = row.getBoundingClientRect();
    return box.width > 0 && box.height > 0;
  });
  const matched = rows.filter(row => {
    const data = source(row);
    return row.matches('yt-lockup-view-model')
      ? data?.contentId === id && data.contentType !== 'LOCKUP_CONTENT_TYPE_PLAYLIST'
      : data?.videoId === id;
  });
  if (matched.length !== 1) return null;
  const row = matched[0]!;
  const data = source(row);
  return { row, data, rows, menu: recommendationMenu(data) };
}

/** Some mobile menus only expose the edit on the card. Bind the sheet to it through a unique sibling action.
 * A visible label, a recent click, or matching option order cannot identify a menu on their own. */
function linkedAction(owner: NonNullable<ReturnType<typeof menuOwner>>, action: Json, name: string, ownToken?: string) {
  const { menu, row, rows } = owner;
  const options = all(menu, 'listItemViewModel');
  const named = options.filter(option => feedbackName(text(option.title)) === name);
  if (named.length !== 1 || named[0] !== action) return null;
  const buttons = [...document.querySelectorAll<HTMLElement>('bottom-sheet-container button[role=menuitem]')].filter(drawnControl);
  const label = (item: HTMLElement) => feedbackName(item.getAttribute('aria-label') || item.textContent || '');
  const matching = buttons.filter(item => label(item) === name);
  if (matching.length !== 1 || buttons.length !== options.length) return null;
  const button = matching[0]!;
  const popup = button.closest('[role=menu]');
  const model = button.closest('yt-list-item-view-model');
  if (!popup || !model || source(model) || button.closest(':disabled, [aria-disabled=true], [aria-pressed=true]') ||
      buttons.some(item => item.closest('[role=menu]') !== popup)) return null;
  const values = all(menu, 'feedbackToken');
  let linked = false;
  for (const sibling of buttons) {
    const data = source(sibling.closest('yt-list-item-view-model'));
    for (const token of all(data, 'feedbackToken')) {
      if (typeof token !== 'string' || !token || token === ownToken || !values.includes(token)) return null;
      if (values.filter(value => value === token).length === 1 &&
          !rows.some(other => other !== row && all(recommendationMenu(source(other)), 'feedbackToken').includes(token))) linked = true;
    }
  }
  return linked ? button : null;
}

/** A flat mobile menu needs both a verified action on the row and a separate link to the popup. */
export function cardOption(path: string, id: string, name: string, matches: (item: Json) => boolean) {
  if (path.startsWith('watch:') || !document.querySelector('bottom-sheet-container button[role=menuitem]')) return null;
  const owner = menuOwner(path, id);
  if (!owner) return null;
  const options = all(owner.menu, 'listItemViewModel').filter(matches);
  return options.length === 1 ? linkedAction(owner, options[0], name) : null;
}

/** Watch later is the only detached playlist edit with a known fixed list and direction. */
export function watchLaterAction(path: string, id: string) {
  return cardOption(path, id, 'save to watch later', item => {
    const endpoints = all(item, 'playlistEditEndpoint');
    const endpoint = endpoints.length === 1 && endpoints[0];
    const edit = endpoint?.actions?.length === 1 && endpoint.actions[0];
    return endpoint?.playlistId === 'WL' && edit?.action === 'ACTION_ADD_VIDEO' && edit.addedVideoId === id;
  });
}

/** The open menu can cover the row and mark it aria-hidden. Only its own visible action can receive the press. */
export function recommendation(path: string, id: string, effect: string, channel: string) {
  const owner = menuOwner(path, id);
  if (!owner) return null;
  const { row, data, rows, menu } = owner;
  if (effect === 'block' && !byChannel(data, channel)) return null;
  const options = [...all(menu, 'menuServiceItemRenderer'), ...all(menu, 'listItemViewModel')]
    .filter(item => feedbackChoice(item)?.effect === effect);
  const action = options.length === 1 && feedbackChoice(options[0]);
  if (!action || all(menu, 'feedbackToken').filter(value => value === action.token).length !== 1) return null;
  // A token present under another card cannot prove which recommendation the site will change.
  if (rows.some(other => other !== row && all(recommendationMenu(source(other)), 'feedbackToken').includes(action.token))) return null;
  const choices = [...document.querySelectorAll<HTMLElement>('ytm-menu-service-item-renderer, yt-list-item-view-model')];
  const visible = choices.filter(choice => {
    if (!drawnControl(choice)) return false;
    const offered = feedbackChoice(source(choice));
    return offered?.effect === effect && offered.token === action.token;
  });
  if (!visible.length && effect !== 'forget') {
    const button = linkedAction(owner, options[0], action.name, action.token);
    return button ? { button, token: action.token } : null;
  }
  if (visible.length !== 1) return null;
  const choice = visible[0]!;
  const button = oneControl([...choice.querySelectorAll<HTMLElement>('button, [role=menuitem]'), ...(choice.matches('[role=menuitem]') ? [choice] : [])]);
  if (!button || button.closest(':disabled, [aria-disabled=true], [inert], [aria-hidden=true]')) return null;
  const label = button.getAttribute('aria-label') || button.textContent || '';
  if (feedbackName(label) !== action.name) return null;
  return { button, token: action.token };
}

export const rowControls = {
  /** Whether a video stands in the open list more than once, so that its ID alone does not say which row is meant. It presses nothing. */
  rowMenu: ({ path, id }: { path: string; id: string; act?: string; text?: string; entry?: string }) => {
    if (!isVideo(id) || !allowed(path)) throw new Error('A row needs a video and a page');
    const rows = here() !== path ? [] : [...document.querySelectorAll<HTMLElement>(ROWS)].filter(row => row.getClientRects().length > 0 && row.querySelector(`a[href*="${id}"]`));
    return rows.length > 1 ? { ready: false, twice: true } : { ready: false };
  },
} satisfies Record<string, Control>;
