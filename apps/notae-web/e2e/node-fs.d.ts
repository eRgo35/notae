// The two Node.js file functions the e2e tests use; the project has no @types/node.
declare module 'node:fs' {
  export function readFileSync(path: string): Uint8Array;
  export function writeFileSync(path: string, data: Uint8Array): void;
}
