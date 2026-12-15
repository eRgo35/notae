/** The version of the app, from the workspace `Cargo.toml` (vite.config.ts). */
declare const __NOTAE_VERSION__: string;

// The File System Access API, in the browsers that have it (Chrome, Edge); the TS DOM lib may lack it.
interface Window {
  showDirectoryPicker(options?: {
    mode?: 'read' | 'readwrite';
  }): Promise<FileSystemDirectoryHandle>;
}
