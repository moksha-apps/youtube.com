import type { Answer } from './network.ts';

/** What one press was meant to change, and what YouTube answered to it. */
interface Attempt { target: string; submissionId: string; attemptId: string; kinds: RegExp; mentions: string[]; pressedAt: number; accepted: boolean | null }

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

/** Counts only an answer sent after the press, of the right kind and about the same thing. */
export function settle(answer: Answer) {
  const waiting = active;
  if (!waiting || waiting.accepted !== null || answer.sentAt < waiting.pressedAt || !waiting.kinds.test(answer.kind)) return;
  // Without the question it cannot be told what was changed, so it stays uncertain.
  const asked = answer.asked && JSON.stringify(answer.asked);
  if (!asked || !waiting.mentions.every(one => asked.includes(one))) return;
  const said = JSON.stringify(answer.body?.actions ?? '');
  const failed = answer.status !== 200 || !!answer.body?.error || answer.body?.status === 'STATUS_FAILED' || /"feedbackResponses":\[\{"isProcessed":false/.test(said);
  waiting.accepted = !failed;
  // A clock keeps the count rising when the page has loaded again in between.
  floor = Math.max(Date.now(), floor + 1);
  revisions.set(waiting.target, floor);
}

export const settled = (submissionId: string) => attempts.get(submissionId)?.accepted != null;

/** Whether YouTube has carried out the last write for this target. */
export const carried = (target: string) => [...attempts.values()].findLast(one => one.target === target)?.accepted === true;

export function writeEvidence(_: Document, args?: any) {
  const target = String(args?.target ?? '');
  const revision = String(revisions.get(target) ?? 0);
  const attempt = args?.submissionId ? attempts.get(args.submissionId) : undefined;
  if (!attempt || attempt.target !== target || attempt.accepted === null) return { target, revision };
  return { target, revision, submissionId: attempt.submissionId, attemptId: attempt.attemptId, accepted: attempt.accepted };
}
