import type { Command, Control } from '@moksha/page';
import { already, begin, carried, settled, type Check, type Mention } from './evidence.ts';
import { headNow, videoNow } from './fresh.ts';
import { account } from './identity.ts';
import { isVideo } from './values.ts';

/** Fields the host adds to every command, the account the app asked for, and the change: `effect` on `id`, from `now` to `to`. */
interface Call { target: string; submissionId: string; attemptId: string; owner: string; effect: string; id: string; now: string; to: string }

/** How the website shows one effect. Every part of it has to come from markup that was seen on the website and written down. */
interface Rule {
  /** The control whose own data names this target and this change. Null when there is none, or more than one. */
  control: (call: Call) => HTMLElement | null;
  /** What that control says about how it is now. Null when it does not say. */
  state: (control: HTMLElement, call: Call) => string | null;
  /** The question a press sends, and what it has to name. */
  kinds: RegExp;
  mentions: (call: Call) => Mention[];
  /** Reads from YouTube whether the change is there, for when its answer does not say so itself. */
  check?: (call: Call) => Check;
}

/** No control of the website has been observed with its target and its change on it yet, so the app sends nothing here. */
const RULES: Record<string, Rule> = {};

let marks = 0;
/** Names one element, so that the press goes to it and to nothing that looks the same. */
function locate(element: Element) {
  const mark = String(++marks);
  element.setAttribute('data-moksha', mark);
  return { css: `[data-moksha="${mark}"]` };
}

/** The only place that presses something that changes the account. The app decides which effects may come here. */
const gate: Command<any> = (_, call: Call) => {
  const rule = Object.hasOwn(RULES, call.effect) ? RULES[call.effect] : undefined;
  if (!rule) throw new Error('This is done on the website itself');
  const found = rule.control(call);
  const state = found && rule.state(found, call);
  if (!found || state === null) throw new Error('The page does not say what this would change');
  if (state === call.to) return already(call);
  if (state !== call.now) throw new Error('It is not as the app showed it');
  return {
    // The hidden page is covered, so a press does not wait for the element to be in view.
    steps: [{ op: 'click' as const, target: locate(found), force: true, timeoutMs: 0 }],
    guard: (at: Element | null) => {
      if (at !== found || account() !== call.owner || rule.control(call) !== found || rule.state(found, call) !== call.now) return false;
      begin({ target: call.target, submissionId: call.submissionId, attemptId: call.attemptId, kinds: rule.kinds, mentions: rule.mentions(call), check: rule.check?.(call) });
      return true;
    },
    until: () => settled(call.submissionId),
    deadlineMs: 14_000,
  };
};

export const commands: Record<string, Command<any>> = {
  setLike: gate, setSubscribed: gate, setSaved: gate, setRelated: gate, setFollowing: gate, setKept: gate, setRow: gate,
};

/** A channel by its id, or by its handle as a Short knows it. */
const CHANNEL = /^(UC[\w-]{22}|@[^/?#\s]{1,60})$/;
const VOTES: Record<string, string> = { LIKE: 'like', DISLIKE: 'dislike', INDIFFERENT: 'none' };
const side = (state: unknown) => state === 'on' ? 'true' : state === 'off' ? 'false' : '';

/** How something is now, as YouTube says when it is asked once more. Empty when it does not say, or answers about something else. */
async function told(effect: string, id: string): Promise<string> {
  if (effect === 'like' && isVideo(id)) return VOTES[(await videoNow(id))?.like] ?? '';
  if (effect === 'subscribed' && CHANNEL.test(id)) {
    const head = await headNow(id.startsWith('@') ? `/${id}` : `/channel/${id}`);
    return head && (id.startsWith('@') || head.id === id) ? side(head.state) : '';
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
  carried: ({ id }: { id: string }) => ({ done: carried(id) }),
} satisfies Record<string, Control>;
