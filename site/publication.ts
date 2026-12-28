import { text, type Json } from './values.ts';

const unitMs = { hour: 3_600_000, minute: 60_000, second: 1_000 };
const dayMs = 24 * unitMs.hour;
const clean = (value: string) => value.normalize('NFKC').replace(/[\u061c\u200e\u200f\u2066-\u2069]/g, '')
  .replace(/\s+/g, ' ').trim().toLowerCase();

// Match complete past-tense labels in the page language. A view count, a future
// premiere or an unrelated number in the title cannot establish publication.
function relativeClock(locale: string) {
  // The page and the browser can use different numeral systems for the same language.
  const digits = new Intl.NumberFormat(locale, { useGrouping: false }).format(9876543210).split('').reverse();
  const ascii = (value: string) => value.replace(/\p{Nd}/gu, digit => {
    const at = digits.indexOf(digit);
    if (at >= 0) return String(at);
    for (const zero of ['٠', '۰', '०', '০']) {
      const delta = digit.charCodeAt(0) - zero.charCodeAt(0);
      if (delta >= 0 && delta <= 9) return String(delta);
    }
    return digit;
  });
  const formats = (['long', 'short', 'narrow'] as const).map(style => new Intl.RelativeTimeFormat(locale, { style }));
  return (label: string): number | undefined => {
    const normalized = ascii(label);
    const n = normalized.match(/[0-9]+/g);
    if (n && n.length !== 1) return;
    // Some languages omit the numeral for singular or dual forms.
    for (const amount of n ? [Number(n[0])] : [1, 2]) {
      for (const unit of ['hour', 'minute', 'second'] as const) {
        const age = amount * unitMs[unit];
        if (age >= dayMs) continue;
        if (formats.some(format => ascii(clean(format.format(-amount, unit))) === normalized)) return age;
      }
    }
  };
}

export function timestamp(value: unknown): number | undefined {
  if (typeof value !== 'string' && typeof value !== 'number') return;
  const raw = String(value);
  if (/^\d{10}$/.test(raw)) return Number(raw) * 1000;
  if (/^\d{13}$/.test(raw)) return Number(raw);
  if (!/^\d{4}-\d\d-\d\dT\d\d:\d\d(?::\d\d(?:\.\d{1,9})?)?(?:Z|[+-]\d\d:\d\d)$/.test(raw)) return;
  const time = Date.parse(raw);
  if (Number.isFinite(time) && validDay(raw.slice(0, 10))) return time;
}

function validDay(day: string) {
  return /^\d{4}-\d\d-\d\d$/.test(day) && Number.isFinite(Date.parse(day)) &&
    new Date(day).toISOString().slice(0, 10) === day;
}

/** Resolve relative labels once per batch so cached rows age while the list is open. */
export function publicationClock(now: number, language: string) {
  let localized: ReturnType<typeof relativeClock> | undefined;
  const known = new Map<string, number | undefined>();
  const offset = (label: string) => {
    if (!label || label.length > 96) return;
    const plain = clean(label);
    const english = /^(?:(?:streamed|premiered) )?(\d{1,5}) (hour|minute|second)s? ago$/.exec(plain);
    if (english) return Number(english[1]) * unitMs[english[2] as keyof typeof unitMs];
    if (plain === 'just now') return 0;
    if (!language || !Intl.RelativeTimeFormat) return;
    if (known.has(plain)) return known.get(plain);
    try {
      localized ??= relativeClock(language);
      const elapsed = localized(plain);
      if (known.size < 256) known.set(plain, elapsed);
      return elapsed;
    } catch { return; } // Invalid or unsupported page locale.
  };

  return (item: Json, age: string): number | undefined => {
    if (item.upcomingEventData) return;
    let day = '';
    const label = text(item.publishedTimeText) || age;
    for (const value of [item.publishedAt, item.publishedTimeSeconds, item.publishedTimeMs, item.publishedTime,
      item.publishDate, label, item.uploadDate]) {
      const time = timestamp(value);
      if (time !== undefined) return time <= now && now - time < dayMs ? time : undefined;
      if (!day && typeof value === 'string' && validDay(value)) day = value;
    }
    const elapsed = offset(label);
    if (elapsed !== undefined && elapsed >= dayMs) return;
    if (day) {
      // A calendar day alone cannot establish which side of yesterday's cutoff a video falls on.
      const date = new Date(day + 'T00:00:00');
      const midnight = date.getTime();
      const end = date.setDate(date.getDate() + 1);
      if (midnight > now || end <= now - dayMs) return;
      if (elapsed === undefined) return now < end && now - midnight < dayMs ? midnight : undefined;
      return Math.min(now - elapsed, end - 1);
    }
    return elapsed === undefined ? undefined : now - elapsed;
  };
}
