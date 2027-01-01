import { all, find, text, type Json } from './values.ts';

export const feedbackEffect = (effect: string) => effect === 'hide' || effect === 'block' || effect === 'forget';

export function feedbackName(label: string) {
  return label.trim().toLowerCase().replace(/’/g, "'").replace(/\s+/g, ' ');
}

/** A label or icon alone cannot identify a write. Keep the site's action value in this document. */
export function feedbackChoice(item: Json) {
  const name = feedbackName(text(item?.text ?? item?.title));
  const icon = item?.icon?.iconType ?? find(item?.leadingImage, 'imageName');
  const effect = name === 'not interested' && (icon === 'HIDE' || icon === 'NOT_INTERESTED') ? 'hide'
    : name === "don't recommend this channel" && icon === 'REMOVE' ? 'block'
    : (name === 'remove from watch history' || name === 'remove from history') && icon === 'DELETE' ? 'forget' : '';
  if (!effect || find(item, 'playlistEditEndpoint') || find(item, 'likeEndpoint')) return null;
  const endpoints = all(item, 'feedbackEndpoint');
  const token = endpoints.length === 1 && endpoints[0]?.feedbackToken;
  if (typeof token !== 'string' || !token || token.length > 8192 || /\s/.test(token) || all(item, 'feedbackToken').length !== 1) return null;
  return { effect, name, token };
}
