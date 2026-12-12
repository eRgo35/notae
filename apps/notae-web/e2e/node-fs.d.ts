// The Node.js parts the e2e tests and playwright.config.ts use; the project has no @types/node.
declare module 'node:fs' {
  export function readFileSync(path: string): Uint8Array;
  export function writeFileSync(path: string, data: Uint8Array): void;
}
declare module 'node:process' {
  export const env: Record<string, string | undefined>;
}
