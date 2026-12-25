import type { Answer } from './network.ts';
import type { Json } from './values.ts';

/** A name and the value the question has to hold under it. */
export type Mention = [name: string, value: string];

/** What one press was meant to change, and what YouTube answered to it. */
interface Attempt { target: string; submissionId: string; attemptId: string; kinds: RegExp; mentions: Mention[]; pressedAt: number; accepted: boolean | null }

const KEPT = 60;
const attempts = new Map<string, Attempt>();
const revisions = new Map<string, number>();
let floor = 0;
let active: Attempt | null = null;

export function begin(attempt: Omit<Attempt, 'pressedAt' | 'accepted'>) {
  active = { ...attempt, pressedAt: Date.now(), accepted: null };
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

/** Whether YouTube did what was asked. Null is an answer that does not say so, and the write stays uncertain then. */
function outcome({ kind, status, body, asked }: Answer): boolean | null {
  if (!body || status >= 500 || status === 408) return null;
  if (status !== 200 || body.error) return false;
  if (kind === 'browse/edit_playlist') return body.status === 'STATUS_SUCCEEDED' ? true : body.status === 'STATUS_FAILED' ? false : null;
  if (kind === 'feedback') {
    const said: Json[] = body.feedbackResponses ?? [];
    return asked.feedbackTokens?.length === 1 && said.length === 1 ? said[0].isProcessed === true : null;
  }
  return body.responseContext ? true : null;
}

/** Counts only an answer sent after the press, of the right kind and about the same thing. */
export function settle(answer: Answer) {
  const waiting = active;
  if (!waiting || waiting.accepted !== null || answer.sentAt < waiting.pressedAt || !waiting.kinds.test(answer.kind)) return;
  // Without the question it cannot be told what was changed, so it stays uncertain.
  if (!answer.asked || !waiting.mentions.every(one => holds(answer.asked, one))) return;
  const accepted = outcome(answer);
  if (accepted === null) return;
  waiting.accepted = accepted;
  // A clock keeps the count rising when the page has loaded again in between.
  floor = Math.max(Date.now(), floor + 1);
  revisions.set(waiting.target, floor);
}

export const settled = (submissionId: string) => attempts.get(submissionId)?.accepted != null;

/** Whether YouTube has carried out this very write. */
export const carried = (submissionId: string) => attempts.get(submissionId)?.accepted === true;

export function writeEvidence(_: Document, args?: any) {
  const target = String(args?.target ?? '');
  const revision = String(revisions.get(target) ?? 0);
  const attempt = args?.submissionId ? attempts.get(args.submissionId) : undefined;
  if (!attempt || attempt.target !== target || attempt.accepted === null) return { target, revision };
  return { target, revision, submissionId: attempt.submissionId, attemptId: attempt.attemptId, accepted: attempt.accepted };
}
