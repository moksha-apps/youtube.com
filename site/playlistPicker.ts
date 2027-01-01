import { drawnControl, oneControl } from './player.ts';
import { cardOption } from './rows.ts';
import { all, source, type Json } from './values.ts';

function opensPicker(data: Json, video: string) {
  const reads = all(data, 'addToPlaylistEndpoint');
  if (reads.length !== 1 || reads[0]?.videoId !== video || reads[0].playlistId || reads[0].videoIds ||
      all(data, 'playlistEditEndpoint').length || all(data, 'addToPlaylistCommand').length) return false;
  const routes = all(data, 'apiUrl');
  return routes.length === 1 && routes[0] === '/youtubei/v1/playlist/get_add_to_playlist';
}

/** A Save button can immediately edit the last playlist. Only a read of the chooser is safe here. */
export function playlistChooser(video: string, scope: ParentNode, path: string): HTMLElement | null {
  const controls = scope.querySelectorAll<HTMLElement>(
    'ytm-menu-navigation-item-renderer, ytm-menu-service-item-renderer, yt-list-item-view-model, ytm-button-renderer, button-view-model');
  const matches: HTMLElement[] = [];
  for (const node of controls) {
    if (!drawnControl(node) || !opensPicker(source(node), video)) continue;
    const button = oneControl([...node.querySelectorAll<HTMLElement>('button, [role=menuitem]'),
      ...(node.matches('[role=menuitem]') ? [node] : [])]);
    if (button && !button.closest(':disabled, [aria-disabled=true]')) matches.push(button);
  }
  if (!matches.length && scope === document && path)
    return cardOption(path, video, 'save to playlist', item => opensPicker(item, video));
  return oneControl(matches);
}

/** Read the option itself. Never pair an ordered list of names with an ordered list of buttons. */
export function playlistOptions(video: string, list: string): HTMLElement[] {
  const buttons = document.querySelectorAll<HTMLElement>('button.playlist-add-to-option');
  return [...buttons].filter(button => {
    if (!drawnControl(button) || button.closest(':disabled, [aria-disabled=true], [aria-checked=true], [aria-pressed=true]')) return false;
    const option = button.closest('ytm-playlist-add-to-option-renderer');
    if (!option || option.querySelectorAll('button.playlist-add-to-option').length !== 1) return false;
    const data = source(option);
    if (data?.playlistId !== list || data.containsSelectedVideos !== 'NONE') return false;
    const edits = all(data, 'playlistEditEndpoint');
    if (!edits.length || edits.length > 2 || edits.some(edit => edit?.playlistId !== list || edit.actions?.length !== 1)) return false;
    const actions = edits.map(edit => edit.actions[0]);
    const add = actions.filter(action => action?.action === 'ACTION_ADD_VIDEO' && action.addedVideoId === video);
    return add.length === 1 && actions.every(action => action === add[0] ||
      action?.action === 'ACTION_REMOVE_VIDEO' && action.removedVideoId === video);
  });
}
