import type { Command } from '@moksha/page';
import { begin, settled } from './evidence.ts';
import { account, GUEST } from './identity.ts';
import { drawnControl, oneControl, underVideo } from './player.ts';
import { all, isVideo, source } from './values.ts';
import { commentsFor, partOf, replyTarget } from './watch.ts';

interface Post {
  owner: string;
  id: string;
  video: string;
  parent: string;
  thread: string;
  text: string;
  target: string;
  submissionId: string;
  attemptId: string;
}

const EDITOR = 'ytm-commentbox-renderer, ytm-comment-simplebox-renderer, ytm-comment-reply-dialog-renderer';

/** The thread key comes from the comment renderer itself. Display names and position cannot identify a reply target. */
const destination = (call: Post) => underVideo(() => findDestination(call));
function findDestination(call: Post) {
  if (!call.owner || call.owner === GUEST || account() !== call.owner || !isVideo(call.video) ||
      call.id !== call.video + '/' + call.parent || !partOf(call.video)) return null;
  if (!call.parent) {
    const header = oneControl([...document.querySelectorAll<HTMLElement>('ytm-comments-header-renderer')]);
    return header && commentsFor(call.video, '', parameters(header, false)) ? header : null;
  }
  if (!replyTarget(call.video, call.parent, call.thread)) return null;
  if (!/^[\w.-]{1,220}$/.test(call.parent)) return null;
  return oneControl([...document.querySelectorAll<HTMLElement>('ytm-comment-renderer')].filter(one => source(one)?.commentId === call.parent));
}

/** Keep YouTube’s form identifier inside this document. Never construct a request from it. */
function parameters(root: Element, reply: boolean): string | null {
  const data = source(root);
  const values = all(data, reply ? 'createCommentReplyEndpoint' : 'createCommentEndpoint')
    .map(endpoint => reply ? endpoint?.createReplyParams : endpoint?.createCommentParams);
  return values.length && typeof values[0] === 'string' && values[0] && values.every(value => value === values[0]) ? values[0] : null;
}

const editor = (call: Post, root: HTMLElement) => underVideo(() => findEditor(call, root));
function findEditor(call: Post, root: HTMLElement) {
  const reply = !!call.parent;
  const key = parameters(root, reply);
  const fields = [...document.querySelectorAll<HTMLTextAreaElement>('textarea')].filter(field => drawnControl(field) && field.closest(EDITOR));
  const field = fields.length === 1 ? fields[0] : null;
  const box = field?.closest<HTMLElement>(EDITOR);
  if (!box || !field || field.disabled || field.readOnly || field.closest('[aria-hidden=true], [inert]')) return null;
  const formKey = parameters(box, reply);
  // A detached dialog must carry the very same form as its source. Inline forms can prove the association by containment.
  if ((!root.contains(box) && (!key || key !== formKey)) || !formKey || key && key !== formKey) return null;
  const send = oneControl([...box.querySelectorAll<HTMLElement>('button')].filter(button => {
    const title = (button.getAttribute('aria-label') || button.textContent || '').trim().toLowerCase();
    return title === (reply ? 'reply' : 'comment') || title === 'post';
  }));
  return send ? { field, send, key: formKey } : null;
}

/** A matching, open editor is stronger evidence than stale setup metadata. This read never opens a form. */
export function postStatus(call: Post) {
  if (!call.owner || call.owner === GUEST || account() !== call.owner || !isVideo(call.video) || !partOf(call.video)) return { ready: false };
  const root = destination(call);
  if (root && editor(call, root)?.field.value === '') return { ready: true };
  // Channel setup replaces the form entirely, so detect it before requiring a matching form identifier.
  const header = underVideo(() => oneControl([...document.querySelectorAll<HTMLElement>('ytm-comments-header-renderer')]));
  const create = source(header)?.createRenderer;
  if (all(create, 'prepareAccountEndpoint').length || all(create, 'channelCreationFormEndpoint').length) return { ready: false, channel: true };
  if (!root) return { ready: false };
  const data = call.parent ? source(root) : source(root)?.createRenderer;
  if (all(data, 'prepareAccountEndpoint').length || all(data, 'channelCreationFormEndpoint').length) return { ready: false, channel: true };
  return parameters(root, !!call.parent) ? { ready: false, channel: false } : { ready: false };
}

/** Runs only after a person presses Post. Opening the empty editor cannot submit a draft or create a channel. */
export async function preparePost(call: Post) {
  const status = postStatus(call);
  if (status.ready || status.channel) return status;
  const root = destination(call);
  if (!root) return { ready: false };
  if (!editor(call, root)) {
    const opener = underVideo(() => oneControl([...root.querySelectorAll<HTMLElement>('button')].filter(button => {
      if (button.closest('ytm-commentbox-renderer, ytm-comment-reply-dialog-renderer') || button.matches(':disabled, [aria-disabled=true]')) return false;
      const title = (button.getAttribute('aria-label') || button.textContent || '').trim();
      return call.parent ? /^reply$/i.test(title) : /^add a comment(?:…|\.\.\.)?$/i.test(title);
    })));
    if (!opener || underVideo(() => [...document.querySelectorAll('textarea')].some(drawnControl)) || !parameters(root, !!call.parent)) return { ready: false };
    opener.click();
    for (let i = 0; i < 15 && destination(call) === root && !editor(call, root); i++) await new Promise(done => setTimeout(done, 80));
  }
  return { ready: destination(call) === root && editor(call, root)?.field.value === '' };
}

export function posting(locate: (element: Element) => { css: string }): Command<Post> {
  return (_, call) => {
    const root = destination(call);
    const form = root && editor(call, root);
    if (!root || !form || call.id !== call.target || !call.text?.trim() || call.text.length > 10000 || form.field.value !== '')
      throw new Error('The comment form is no longer available');
    return {
      steps: [
        { op: 'fill', target: locate(form.field), value: call.text, force: true, timeoutMs: 0 },
        { op: 'click', target: locate(form.send), force: true, timeoutMs: 0 },
      ],
      guard: (element: Element | null, completed: number) => {
        if (destination(call) !== root) return false;
        const now = editor(call, root);
        if (!now || now.field !== form.field || now.send !== form.send || now.key !== form.key) return false;
        if (completed === 0) return element === form.field && form.field.value === '';
        if (completed !== 1 || element !== form.send || form.send.closest(':disabled, [aria-disabled=true], [inert]') || form.field.value !== call.text) return false;
        begin({ target: call.target, submissionId: call.submissionId, attemptId: call.attemptId,
          kinds: call.parent ? /^comment\/create_comment_reply$/ : /^comment\/create_comment$/,
          mentions: [[call.parent ? 'createReplyParams' : 'createCommentParams', form.key], ['commentText', call.text]] });
        return true;
      },
      until: () => settled(call.submissionId),
      deadlineMs: 14_000,
    };
  };
}
