import type { Answer } from './network.ts';
import { all, type Json } from './values.ts';

/** A name and the value the question has to hold under it. */
export type Mention = [name: string, value: string];

/** Reads from YouTube once more whether the change is there. */
export type Check = () => Promise<boolean>;

/** What one press was meant to change, and what YouTube answered to it. */
interface Attempt { target: string; submissionId: string; attemptId: string; kinds: RegExp; mentions: Mention[]; pressedAt: number; accepted: boolean | null; check?: Check; checking: boolean; expires?: ReturnType<typeof setTimeout> }

const KEPT = 60;
const attempts = new Map<string, Attempt>();
const revisions = new Map<string, number>();
let floor = 0;
let active: Attempt | null = null;

export function begin(attempt: Omit<Attempt, 'pressedAt' | 'accepted' | 'checking'>) {
  active = { ...attempt, pressedAt: Date.now(), accepted: null, checking: false };
  attempts.set(attempt.submissionId, active);
  // Closing the menu can interrupt the command. A fresh read of the named playlist can still verify the result.
  if (attempt.check && attempt.mentions.some(([key]) => key === 'action')) {
    const pending = active;
    setTimeout(() => {
      if (active === pending && pending.accepted === null && pending.check && !pending.checking) void confirm(pending, pending.check);
    }, 600);
  }
  if (attempt.mentions.some(([key]) => key === 'commentText' || key === 'actions' || key === 'feedbackTokens')) {
    // Drop form data and feedback tokens even when the site never responds.
    const pending = active;
    pending.expires = setTimeout(() => {
      pending.mentions = [];
      if (active === pending) active = null;
    }, 14_000);
  }
  if (attempts.size > KEPT) attempts.delete(attempts.keys().next().value!);
}

/** YouTube shows already what was asked for. The host confirms nothing without evidence, so the page's own state is it. */
export function already(attempt: Pick<Attempt, 'target' | 'submissionId' | 'attemptId'>) {
  begin({ ...attempt, kinds: /^$/, mentions: [] });
  active!.accepted = true;
  floor = Math.max(Date.now(), floor + 1);
  revisions.set(attempt.target, floor);
  return { satisfied: true };
}

/** Whether a question holds this value under this name, however deep YouTube puts it. */
const holds = (asked: Json, [name, value]: Mention): boolean => !!asked && typeof asked === 'object'
  && Object.entries(asked).some(([key, held]) => key === name && (held === value || Array.isArray(held) && held.includes(value)) || holds(held, [name, value]));

/** Whether YouTube did what was asked. Null is an answer that does not say so. */
function outcome({ kind, status, body, asked }: Answer): boolean | null {
  if (!body || status >= 500 || status === 408) return null;
  if (status !== 200 || body.error) return false;
  if (kind === 'browse/edit_playlist') {
    if (body.status === 'STATUS_FAILED') return false;
    // The response alone does not say which copy remains. Check the exact playlist for a typed edit.
    if (asked.actions) return null;
    return body.status === 'STATUS_SUCCEEDED' ? true : null;
  }
  if (kind === 'comment/create_comment' || kind === 'comment/create_comment_reply') {
    const action = kind === 'comment/create_comment' ? 'createCommentAction' : 'createCommentReplyAction';
    const created = all(body.actions, action);
    const ids = created.length === 1 ? all(created[0], 'commentId') : [];
    return ids.length > 0 && typeof ids[0] === 'string' && ids[0] && ids.every(id => id === ids[0]) ? true : null;
  }
  if (kind === 'comment/perform_comment_action') {
    const results = body.actionResults;
    return asked.actions?.length === 1 && results?.length === 1 && typeof results[0]?.succeeded === 'boolean'
      ? results[0].succeeded : null;
  }
  if (kind === 'feedback') {
    const said: Json[] = body.feedbackResponses ?? [];
    return Array.isArray(said) && said.length === 1 && typeof said[0]?.isProcessed === 'boolean' ? said[0].isProcessed : null;
  }
  if (kind.startsWith('subscription/')) {
    const said = all(body.actions, 'updateSubscribeButtonAction').find(one => holds(asked, ['channelIds', one.channelId]));
    if (typeof said?.subscribed === 'boolean') return said.subscribed === (kind === 'subscription/subscribe');
  }
  return null;
}

/** Counts only an answer sent after the press, of the right kind and about the same thing. */
export function settle(answer: Answer) {
  const waiting = active;
  if (!waiting || waiting.accepted !== null || answer.sentAt < waiting.pressedAt || !waiting.kinds.test(answer.kind)) return;
  // Without the question it cannot be told what was changed, so it stays uncertain.
  if (!answer.asked || !waiting.mentions.every(one => holds(answer.asked, one))) return;
  if (answer.kind === 'feedback') {
    const sent = answer.asked.feedbackTokens;
    if (!Array.isArray(sent) || sent.length !== 1 || waiting.mentions.length !== 1 ||
        waiting.mentions[0]?.[0] !== 'feedbackTokens' || sent[0] !== waiting.mentions[0][1]) return;
  }
  if (answer.kind === 'browse/edit_playlist' && waiting.mentions.some(([key]) => key === 'action')) {
    const edits = answer.asked.actions;
    if (!Array.isArray(edits) || edits.length !== 1 || !waiting.mentions.every(([key, value]) =>
      (key === 'playlistId' ? answer.asked[key] : edits[0]?.[key]) === value)) return;
  }
  const accepted = outcome(answer);
  if (accepted !== null) {
    decide(waiting, accepted);
    if (accepted && answer.kind.startsWith('comment/create_comment')) return waiting.target;
    return;
  }
  if (answer.status === 200 && answer.body?.responseContext && waiting.check && !waiting.checking) void confirm(waiting, waiting.check);
}

function decide(attempt: Attempt, accepted: boolean) {
  attempt.accepted = accepted;
  clearTimeout(attempt.expires);
  attempt.mentions = [];
  // A clock keeps the count rising when the page has loaded again in between.
  floor = Math.max(Date.now(), floor + 1);
  revisions.set(attempt.target, floor);
}

/** When YouTube is asked, in milliseconds after its answer and after each other. A change can take it a moment to show. */
const ASKS = [0, 1_500, 3_000];
/** An answer that says nothing is no evidence, and neither is the website's button, which changes before YouTube has answered. */
async function confirm(attempt: Attempt, check: Check) {
  attempt.checking = true;
  for (const ms of ASKS) {
    await new Promise(done => setTimeout(done, ms));
    if (attempt.accepted !== null) return;
    const matched = await check().catch(() => false);
    if (attempt.accepted !== null) return;
    if (matched) return decide(attempt, true);
  }
}

export const settled = (submissionId: string) => attempts.get(submissionId)?.accepted != null;

/** Whether YouTube has carried out this very write. */
export const carried = (submissionId: string) => attempts.get(submissionId)?.accepted === true;

/** Recovery must refer to the original press, even when another gesture would reverse the direction. */
export function previous(id: string, attempt: string, target: string) {
  const entry = attempts.get(id);
  if (!entry || entry.attemptId !== attempt || entry.target !== target || entry.accepted === null) return {};
  return { status: entry.accepted ? 'confirmed' : 'rejected' };
}

export function writeEvidence(_: Document, args?: any) {
  const target = String(args?.target ?? '');
  const revision = String(revisions.get(target) ?? 0);
  const attempt = args?.submissionId ? attempts.get(args.submissionId) : undefined;
  if (!attempt || attempt.target !== target || attempt.accepted === null) return { target, revision };
  return { target, revision, submissionId: attempt.submissionId, attemptId: attempt.attemptId, accepted: attempt.accepted };
}
