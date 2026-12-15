/**
 * The `version` under `[workspace.package]` of the root Cargo.toml: the version the app shows.
 * @param {string} cargoToml
 * @returns {string}
 */
export function workspaceVersion(cargoToml) {
  const table = /^\[workspace\.package\]\s*$([\s\S]*?)(?=^\[|(?![\s\S]))/m.exec(cargoToml);
  const version = table?.[1] && /^version\s*=\s*"([^"]+)"/m.exec(table[1]);
  if (!version?.[1]) throw new Error('no version under [workspace.package] in Cargo.toml');
  return version[1];
}
