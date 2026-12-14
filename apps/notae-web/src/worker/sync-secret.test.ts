import { afterEach, expect, test } from 'vitest';
import { forgetSecret, loadSecret, saveSecret } from './sync-secret';

afterEach(forgetSecret);

const secret = (server: string) => ({ server, seedHex: 'ab'.repeat(32) });

test('secret_round_trips_and_forgets', async () => {
  expect(await loadSecret()).toBeNull();
  await saveSecret(secret('https://one.example'));
  expect(await loadSecret()).toEqual(secret('https://one.example'));
  await saveSecret(secret('https://two.example'));
  expect(await loadSecret()).toEqual(secret('https://two.example'));
  await forgetSecret();
  expect(await loadSecret()).toBeNull();
});

test('saving_and_forgetting_at_once_happen_in_order', async () => {
  void saveSecret(secret('https://one.example'));
  void forgetSecret();
  void saveSecret(secret('https://two.example'));
  expect(await loadSecret()).toEqual(secret('https://two.example'));
  void saveSecret(secret('https://three.example'));
  void forgetSecret();
  expect(await loadSecret()).toBeNull();
});
