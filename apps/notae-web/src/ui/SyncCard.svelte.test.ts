import { flushSync, mount, tick, unmount } from 'svelte';
import { afterEach, expect, test, vi } from 'vitest';
import golden from '../lib/core/golden-library.json';
import type { QrMatrix, QrPayload, Snapshot, SyncError, SyncInfo } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import type { ToWorker } from '../lib/protocol';
import SyncCard from './SyncCard.svelte';

const OFF = (golden as Snapshot).sync;
const ON: SyncInfo = {
  ...OFF,
  phase: 'On',
  server: 'https://sync.example.com',
  last_success_ms: Date.now() - 5 * 60_000,
};
const WORDS = Array.from({ length: 24 }, (_, i) => `word${i}`).join(' ');
const PAYLOAD: QrPayload = { server: 'https://scanned.example.com', words: WORDS };
// Two by two: dark on the diagonal.
const MATRIX: QrMatrix = { size: 2, dark: [true, false, false, true] };

let shown: ReturnType<typeof mount> | null = null;

/** The card for [sync]: what it sent, the words and codes it asked for, and the props to change. */
function render(sync: SyncInfo, refused: SyncError | null = null) {
  setLanguage('en');
  const sent: ToWorker[] = [];
  const asked: string[] = [];
  const target = document.body.appendChild(document.createElement('div'));
  const props = $state({
    sync,
    refused,
    host: {
      send: (m: ToWorker) => void sent.push(m),
      syncWords: async () => {
        asked.push('words');
        return WORDS;
      },
      syncQr: async () => {
        asked.push('qr');
        return MATRIX;
      },
      decodeQr: async (): Promise<QrPayload | null> => {
        asked.push('decode');
        return PAYLOAD;
      },
    },
  });
  shown = mount(SyncCard, { target, props });
  flushSync();
  return { target, sent, asked, props };
}

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
  vi.restoreAllMocks();
});

const buttons = (root: ParentNode) =>
  [...root.querySelectorAll('button')].map((b) => b.textContent?.trim());
const button = (root: ParentNode, name: string) =>
  [...root.querySelectorAll('button')].find((b) => b.textContent?.trim() === name)!;
const switches = (root: ParentNode) => [
  ...root.querySelectorAll<HTMLInputElement>('input[role=switch]'),
];
const address = (root: ParentNode) => root.querySelector<HTMLInputElement>('input[type=url]')!;
const words = (root: ParentNode) => root.querySelector('textarea')!;

function type(field: HTMLInputElement | HTMLTextAreaElement, text: string): void {
  field.value = text;
  field.dispatchEvent(new InputEvent('input', { bubbles: true }));
  flushSync();
}

async function click(root: ParentNode, name: string): Promise<void> {
  button(root, name).click();
  await tick();
  await tick();
}

test('off_state_shows_address_create_join_scan', () => {
  const { target, asked } = render(OFF);
  expect(target.textContent).toContain('Everything is encrypted with a code that stays with you.');
  expect(address(target).labels?.[0]?.textContent).toContain('Server address');
  expect(address(target).value).toBe('');
  expect(words(target).labels?.[0]?.textContent).toContain('Code words');
  expect(words(target).autocomplete).toBe('off');
  expect(buttons(target)).toEqual(['Create code', 'Join', 'Scan QR code']);
  expect(button(target, 'Create code').disabled).toBe(true);
  expect(button(target, 'Join').disabled).toBe(true);
  expect(asked).toEqual([]);
});

test('off_state_says_why_sync_is_off', () => {
  const { target, props } = render({ ...OFF, last_error: { type: 'NoChain' } });
  expect(target.querySelector('.error')?.textContent).toBe(
    'No sync data for this code on this server',
  );
  // A newer refusal comes first.
  props.refused = { type: 'BadAddress' };
  flushSync();
  expect(target.querySelector('.error')?.textContent).toBe(
    'Enter an address that starts with https://',
  );
});

test('create_sends_syncCreate_with_the_typed_address', async () => {
  const { target, sent } = render(OFF);
  type(address(target), '  https://sync.example.com ');
  await click(target, 'Create code');
  expect(sent).toEqual([{ type: 'syncCreate', server: 'https://sync.example.com' }]);
});

test('join_sends_words_and_address', async () => {
  const { target, sent, props } = render(OFF);
  type(address(target), 'https://sync.example.com');
  type(words(target), ` ${WORDS}\n`);
  await click(target, 'Join');
  expect(sent).toEqual([{ type: 'syncJoin', server: 'https://sync.example.com', words: WORDS }]);
  // Refused at once, the words stay to be corrected; once the join starts they are gone.
  expect(words(target).value).toContain('word23');
  props.sync = { ...OFF, phase: 'Joining', server: 'https://sync.example.com', running: true };
  flushSync();
  props.sync = { ...OFF, last_error: { type: 'NoChain' } };
  flushSync();
  expect(words(target).value).toBe('');
  expect(address(target).value).toBe('https://sync.example.com');
});

test('on_state_shows_status_switches_and_actions', async () => {
  const { target, sent, props } = render(ON);
  const status = () => target.querySelector('[role=status]')!;
  expect(target.textContent).toContain('https://sync.example.com');
  expect(status().textContent?.trim()).toBe('Last synced 5 minutes ago');
  expect(switches(target).map((s) => s.labels?.[0]?.textContent?.trim())).toEqual([
    'Sync everything',
    'Favorites',
    'Sets',
    'Score notes',
    'Drawings',
    'Recent',
    'Settings',
  ]);
  await click(target, 'Sync now');
  await click(target, 'Turn off sync');
  expect(sent).toEqual([{ type: 'syncNow' }, { type: 'syncLeave' }]);

  const statusFor = (change: Partial<SyncInfo>) => {
    props.sync = { ...ON, ...change };
    flushSync();
    return status().textContent?.trim();
  };
  expect(statusFor({ last_success_ms: null })).toBe('Not synced yet');
  expect(statusFor({ last_error: { type: 'Server', status: 503 } })).toBe(
    'The server returned an error (503)',
  );
  expect(status().classList).toContain('error');
  expect(statusFor({ last_error: { type: 'TooLarge', records: 2 } })).toBe(
    '2 items are too large to sync',
  );
  expect(statusFor({ running: true, last_error: { type: 'BadResponse' } })).toBe('Syncing…');
  expect(status().classList).not.toContain('error');
  expect(button(target, 'Sync now').disabled).toBe(true);
  expect(button(target, 'Delete data on the server').disabled).toBe(true);
  expect(button(target, 'Turn off sync').disabled).toBe(false);
});

test('sync_everything_on_disables_nothing_and_turning_a_kind_off_clears_everything', () => {
  // The kinds' own choices do not show while everything syncs.
  const kinds = { ...ON.kinds, everything: true, sets: false };
  const { target, sent, props } = render({ ...ON, kinds });
  expect(switches(target).every((s) => s.checked && !s.disabled)).toBe(true);
  switches(target)[5]!.click();
  const chosen = {
    everything: false,
    favorites: true,
    sets: true,
    score_notes: true,
    drawings: true,
    recent: false,
    settings: true,
  };
  expect(sent).toEqual([{ type: 'syncSetKinds', kinds: chosen }]);
  props.sync = { ...ON, kinds: chosen };
  flushSync();
  expect(switches(target).map((s) => s.checked)).toEqual([
    false,
    true,
    true,
    true,
    true,
    false,
    true,
  ]);
  switches(target)[0]!.click();
  expect(sent.at(-1)).toEqual({ type: 'syncSetKinds', kinds: { ...chosen, everything: true } });
});

test('qr_is_hidden_until_show_qr', async () => {
  const { target, asked, props } = render(ON);
  expect(asked).toEqual([]);
  expect(target.textContent).not.toContain('word0');
  await click(target, 'Your code');
  expect(target.textContent).toContain(WORDS);
  expect(target.textContent).toContain('Keep this code secret.');
  expect(asked).toEqual(['words']);
  expect(target.querySelector('canvas')).toBeNull();

  await click(target, 'Show QR code');
  expect(asked).toEqual(['words', 'qr']);
  const canvas = target.querySelector('canvas')!;
  // Two modules and a quiet zone of four on each side, dark on white whatever the theme.
  const unit = canvas.width / 10;
  expect(Number.isInteger(unit)).toBe(true);
  const context = canvas.getContext('2d')!;
  const grey = (row: number, column: number) =>
    context.getImageData((column + 0.5) * unit, (row + 0.5) * unit, 1, 1).data[0];
  expect([grey(4, 4), grey(4, 5), grey(5, 4), grey(5, 5)]).toEqual([0, 255, 255, 0]);
  expect([grey(0, 0), grey(3, 4), grey(9, 9)]).toEqual([255, 255, 255]);
  await click(target, 'Hide QR code');
  expect(target.querySelector('canvas')).toBeNull();

  // Nothing of it is left once sync goes off.
  await click(target, 'Show QR code');
  props.sync = OFF;
  flushSync();
  props.sync = ON;
  flushSync();
  expect(target.textContent).not.toContain('word0');
  expect(target.querySelector('canvas')).toBeNull();
});

test('copy_puts_the_words_on_the_clipboard', async () => {
  const copied = vi.spyOn(navigator.clipboard, 'writeText').mockResolvedValue();
  const { target } = render(ON);
  await click(target, 'Your code');
  await click(target, 'Copy');
  expect(copied).toHaveBeenCalledExactlyOnceWith(WORDS);
  expect(buttons(target)).toContain('Copied');
});

test('delete_asks_for_confirmation_first', async () => {
  const { target, sent } = render(ON);
  const dialog = () => target.querySelector('dialog[open]');
  await click(target, 'Delete data on the server');
  expect(dialog()?.textContent).toContain('Delete synced data?');
  await click(dialog()!, 'Cancel');
  expect(dialog()).toBeNull();
  expect(sent).toEqual([]);
  await click(target, 'Delete data on the server');
  await click(dialog()!, 'Delete');
  expect(dialog()).toBeNull();
  expect(sent).toEqual([{ type: 'syncDelete' }]);
});

test('no_camera_falls_back_to_words', async () => {
  const camera = vi
    .spyOn(navigator.mediaDevices, 'getUserMedia')
    .mockRejectedValue(new DOMException('no', 'NotAllowedError'));
  const { target, sent, props } = render(OFF);
  await click(target, 'Scan QR code');
  await vi.waitFor(() =>
    expect(target.querySelector('.error')?.textContent).toBe(
      'No camera access. Type the code words instead.',
    ),
  );
  expect(camera).toHaveBeenCalledWith({ video: { facingMode: 'environment' } });
  expect(target.querySelector('dialog[open]')).toBeNull();
  expect(document.activeElement).toBe(words(target));
  expect(sent).toEqual([]);

  // The words typed instead are refused: that is what the card says now.
  const error = () => target.querySelector('.error')?.textContent;
  type(address(target), 'https://sync.example.com');
  type(words(target), 'one two');
  await click(target, 'Join');
  props.refused = { type: 'BadCode', detail: '' };
  flushSync();
  expect(error()).toContain('The code was not accepted.');
  await click(target, 'Scan QR code');
  await vi.waitFor(() => expect(error()).toContain('No camera access.'));
  await click(target, 'Create code');
  props.refused = { type: 'BadAddress' };
  flushSync();
  expect(error()).toBe('Enter an address that starts with https://');
});

/** A camera that shows a grey picture. */
function fakeCamera(): MediaStream {
  const canvas = document.createElement('canvas');
  canvas.width = 64;
  canvas.height = 48;
  const context = canvas.getContext('2d')!;
  const stream = canvas.captureStream(30);
  const timer = setInterval(() => {
    if (stream.getTracks().every((track) => track.readyState === 'ended')) clearInterval(timer);
    context.fillStyle = '#808080';
    context.fillRect(0, 0, 64, 48);
  }, 30);
  vi.spyOn(navigator.mediaDevices, 'getUserMedia').mockResolvedValue(stream);
  return stream;
}

test('a_scanned_code_joins_only_once_its_server_is_confirmed', async () => {
  const stream = fakeCamera();
  const { target, sent } = render(OFF);
  const dialog = () => target.querySelector('dialog[open]');
  await click(target, 'Scan QR code');
  expect(dialog()?.textContent).toContain('Point the camera at the QR code');
  await vi.waitFor(() => expect(dialog()?.textContent).toContain('Join sync on this server?'), {
    timeout: 5000,
  });
  expect(dialog()?.textContent).toContain('https://scanned.example.com');
  expect(dialog()?.textContent).not.toContain('word0');
  expect(stream.getTracks().every((track) => track.readyState === 'ended')).toBe(true);
  expect(sent).toEqual([]);
  await click(dialog()!, 'Join');
  expect(dialog()).toBeNull();
  expect(sent).toEqual([{ type: 'syncJoin', ...PAYLOAD }]);
});

test('closing_the_scanner_stops_the_camera', async () => {
  const stream = fakeCamera();
  const { target, sent } = render(OFF);
  await click(target, 'Scan QR code');
  await click(target.querySelector('dialog[open]')!, 'Cancel');
  expect(target.querySelector('dialog[open]')).toBeNull();
  await vi.waitFor(() =>
    expect(stream.getTracks().every((track) => track.readyState === 'ended')).toBe(true),
  );
  expect(sent).toEqual([]);
});
