import { expect, test } from '@playwright/test';

// The Worker installs the OPFS pool before the core opens its data files; in the other order
// SQLite would quietly use a VFS that keeps nothing. The pool names each file it holds in the
// first bytes of its slot.
test('the core keeps its data files in the OPFS pool', async ({ page }) => {
  await page.goto('/');
  await expect(page.getByRole('button', { name: 'Choose ZIP file' })).toBeVisible();
  const pooled = await page.evaluate(async () => {
    const root = await navigator.storage.getDirectory();
    const pool = await root.getDirectoryHandle('.opfs-sahpool');
    const slots = await pool.getDirectoryHandle('.opaque');
    const names: string[] = [];
    for await (const slot of slots.values()) {
      if (slot.kind !== 'file') continue;
      const head = new Uint8Array(await (await slot.getFile()).slice(0, 512).arrayBuffer());
      const end = head.indexOf(0);
      names.push(new TextDecoder().decode(head.subarray(0, end < 0 ? head.length : end)));
    }
    return names;
  });
  expect(pooled).toContain('data.sqlite');
});
