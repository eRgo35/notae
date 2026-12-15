import { expect, test } from 'vitest';
import rootCargoToml from '../../../Cargo.toml?raw';
import { workspaceVersion } from './workspace-version.mjs';

test('reads the version under [workspace.package]', () => {
  expect(workspaceVersion('[workspace.package]\nversion = "0.21.0"\n')).toBe('0.21.0');
});

test('a [package] version alone is not the workspace version', () => {
  expect(() => workspaceVersion('[package]\nversion = "0.21.0"\n')).toThrow();
});

test('ignores versions of other tables', () => {
  const toml =
    '[workspace.package]\nedition = "2024"\n\n[workspace.dependencies]\nversion = "9.9.9"\n';
  expect(() => workspaceVersion(toml)).toThrow();
});

test('the root Cargo.toml has one', () => {
  expect(workspaceVersion(rootCargoToml)).toMatch(/^\d+\.\d+\.\d+$/);
});
