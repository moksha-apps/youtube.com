import type { Answer } from './network.ts';
import { all, type Json } from './values.ts';

/** A name and the value the question has to hold under it. */
export type Mention = [name: string, value: string];

/** What one press was meant to change, and what YouTube answered to it. */
interface Attempt { target: string; submissionId: string; attemptId: string; kinds: RegExp; mentions: Mention[]; pressedAt: number; accepted: boolean | null; shows?: () => boolean; answeredAt: number }

const KEPT = 60;
const attempts = new Map<string, Attempt>();
const revisions = new Map<string, number>();
let floor = 0;
let active: Attempt | null = null;

export function begin(attempt: Omit<Attempt, 'pressedAt' | 'accepted' | 'answeredAt'>) {
  active = { ...attempt, pressedAt: Date.now(), accepted: null, answeredAt: 0 };
  attempts.set(attempt.submissionId, active);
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

/** Whether YouTube did what was asked. Null is an answer that does not say so, and the write stays uncertain until the page shows it. */
function outcome({ kind, status, body, asked }: Answer): boolean | null {
  if (!body || status >= 500 || status === 408) return null;
  if (status !== 200 || body.error) return false;
  if (kind === 'browse/edit_playlist') return body.status === 'STATUS_SUCCEEDED' ? true : body.status === 'STATUS_FAILED' ? false : null;
  if (kind === 'feedback') {
    const said: Json[] = body.feedbackResponses ?? [];
    return asked.feedbackTokens?.length === 1 && said.length === 1 && typeof said[0].isProcessed === 'boolean' ? said[0].isProcessed : null;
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
  const accepted = outcome(answer);
  if (accepted !== null) return decide(waiting, accepted);
  if (answer.status === 200 && answer.body?.responseContext) waiting.answeredAt = Date.now();
}

function decide(attempt: Attempt, accepted: boolean) {
  attempt.accepted = accepted;
  // A clock keeps the count rising when the page has loaded again in between.
  floor = Math.max(Date.now(), floor + 1);
  revisions.set(attempt.target, floor);
}

/** The website shows a press at once and takes it back when YouTube refuses, so its button counts a moment after the answer. */
const SETTLES = 700;
function look(submissionId: string) {
  const attempt = attempts.get(submissionId);
  if (attempt && attempt === active && attempt.accepted === null && attempt.answeredAt && Date.now() - attempt.answeredAt > SETTLES && attempt.shows?.()) decide(attempt, true);
  return attempt;
}

export const settled = (submissionId: string) => look(submissionId)?.accepted != null;

/** Whether YouTube has carried out this very write. */
export const carried = (submissionId: string) => look(submissionId)?.accepted === true;

export function writeEvidence(_: Document, args?: any) {
  const target = String(args?.target ?? '');
  const revision = String(revisions.get(target) ?? 0);
  const attempt = args?.submissionId ? look(args.submissionId) : undefined;
  if (!attempt || attempt.target !== target || attempt.accepted === null) return { target, revision };
  return { target, revision, submissionId: attempt.submissionId, attemptId: attempt.attemptId, accepted: attempt.accepted };
}
