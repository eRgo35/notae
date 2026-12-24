<script lang="ts">
  import { watchCompactWindow } from './lib/compact-window';
  import { watchSystemLanguage } from './lib/system-language';
  import { flushSync, untrack } from 'svelte';
  import { runBackfill } from './lib/backfill';
  import { CoreClient, unsupported } from './lib/core/client';
  import type { Action, Backfill, Effect, Snapshot, SyncError } from './lib/core/types';
  import { installBack } from './lib/history';
  import { applyLanguage, language, t } from './lib/i18n';
  import type { FromWorker, ImportState, LinkStatus } from './lib/protocol';
  import { openScore, scoreFile, warmPdfjs } from './lib/pdf';
  import { download, exportFile, shareScores, shareSet } from './lib/share';
  import { closeDialog, screenChange, type ScreenMotion } from './lib/motion';
  import { keepData } from './lib/storage';
  import { acquireTab, type Guard } from './lib/tab-guard';
  import Banner from './ui/Banner.svelte';
  import Blocked from './ui/Blocked.svelte';
  import CoreDialogs from './ui/CoreDialogs.svelte';
  import Library, { keptLibrary } from './ui/Library.svelte';
  import LibrarySheet from './ui/LibrarySheet.svelte';
  import Licenses from './ui/Licenses.svelte';
  import Loading from './ui/Loading.svelte';
  import Search from './ui/Search.svelte';
  import Settings from './ui/Settings.svelte';
  import Setup from './ui/Setup.svelte';
  import Tour from './ui/Tour.svelte';
  import { keepThumbnails, setThumbnailReader } from './ui/Thumb.svelte';
  import TransferProgress from './ui/TransferProgress.svelte';
  import UpdatePrompt from './ui/UpdatePrompt.svelte';
  import Viewer from './ui/Viewer.svelte';
  import { opfsDir } from './worker/dir';

  type Block = { title?: string; message: string; action: 'take_over' | 'reload' | null };

  let block = $state<Block | null>(null);
  let snapshot = $state.raw<Snapshot | null>(null);
  /**
   * What the library shows: the snapshot while it is on screen, and the last one it had under Search, Settings and an
   * open score, where it stays put instead of being built again on the way back (#166).
   */
  let library = $state.raw<Snapshot | null>(null);
  const libraryShown = $derived(snapshot?.screen.type === 'Library' && snapshot.viewer === null);
  /** The ZIP import in progress, why the last one failed, or what its package lacked. */
  let importState = $state<ImportState | null>(null);
  /**
   * The tour was finished here and the core has not said so yet: it goes at once, not on the core's answer, which a
   * busy Worker or a screen change can hold back.
   */
  let tourFinished = $state(false);
  /**
   * The tour was finished and the core may not have stored it: kept in the browser too, since a reload drops what the
   * Worker has not read yet. The next page tells the core again (#174).
   */
  const TOUR_UNSTORED_KEY = 'notae-tour-unstored';
  let tourUnstored = readTourUnstored();
  /** The first-run tour, over the library only, once an import's dialog is gone. */
  const tourShown = $derived(
    libraryShown && snapshot?.show_tour === true && importState === null && !tourFinished,
  );
  /** The running or last import came from a folder, so its failures speak of a folder. */
  let fromFolder = $state(false);
  let importDialog = $state<HTMLDialogElement>();
  /** The link the library is kept up to date from, and how its last check went. */
  let link = $state<LinkStatus | null>(null);
  let librarySheet = $state(false);
  /** Why the last Create or Join of sync was refused before anything was sent; shown until the next try or screen. */
  let syncRefused = $state<SyncError | null>(null);
  /** The library is back from Search, which gives the keyboard back to the Search button. */
  let fromSearch = $state(false);
  let fileInput: HTMLInputElement;
  /** The file chooser for "Import sets": an export file or a shared set. */
  let importInput: HTMLInputElement;
  let replaceDialog: HTMLDialogElement;
  /** The file waiting for the user to confirm it replaces the library. */
  let chosen = $state<File | FileSystemDirectoryHandle | null>(null);
  let client = $state.raw<CoreClient | null>(null);
  let guard: Guard | null = null;
  /** Stops the browser's Back from going to the core. */
  let uninstallBack: (() => void) | null = null;
  /** Stops telling the core the window's width class (#207). */
  let unwatchCompact: (() => void) | null = null;
  let unwatchLanguage: (() => void) | null = null;
  let settingsView = $state<Settings>();
  let libraryView = $state<Library>();
  /** The generation folder under `notae-library/` the library's files are in. */
  let libraryDir = $state<string | null>(null);
  /** Stops the back-fill that runs, if any. */
  let backfill: AbortController | null = null;
  /** Where the library was scrolled when another screen came over it: the page is that screen's until it goes. */
  let placeOfLibrary = 0;
  /**
   * The first score on the screen as another screen came over the library, and its top on the screen. The scores above
   * it may come back at other heights (content-visibility keeps only an estimate of a score out of view), so the place
   * is put back by it, not by the scroll alone (#185).
   */
  let scoreAtPlace: { id: string; top: number } | null = null;
  /** Another screen is over the library, or was until this update. */
  let libraryAway = false;
  /** Where Search was scrolled when a score opened over it: Search is built again when the score closes. */
  let placeOfSearch = 0;
  const viewerOpen = $derived(snapshot?.viewer != null);
  let keptBox = $state<HTMLElement>();

  async function open(): Promise<void> {
    if (unsupported()) {
      block = { message: t('web_unsupported'), action: null };
      return;
    }
    guard = await acquireTab();
    guard.onTaken(() => stop({ message: t('web_taken_over'), action: 'reload' }));
    if (guard.state === 'held') run();
    else
      block = { title: t('web_other_tab'), message: t('web_other_tab_why'), action: 'take_over' };
  }

  function run(): void {
    block = null;
    client = CoreClient.start(onMessage);
    const started = client;
    // A narrow Settings page goes back to the list before Settings closes; a drag or the picking in the library ends
    // before the core goes back a section, or out of the app.
    uninstallBack = installBack(
      async () => settingsView?.back() === true || libraryView?.back() === true || started.back(),
    );
    setThumbnailReader((name) => started.readData(name));
    started.send({ type: 'syncForeground' });
    unwatchCompact = watchCompactWindow((action) => started.send({ type: 'dispatch', action }));
    unwatchLanguage = watchSystemLanguage((action) => started.send({ type: 'dispatch', action }));
  }

  function stop(next: Block): void {
    uninstallBack?.();
    uninstallBack = null;
    unwatchCompact?.();
    unwatchCompact = null;
    unwatchLanguage?.();
    unwatchLanguage = null;
    backfill?.abort();
    backfill = null;
    client?.stop();
    client = null;
    arriving = null;
    snapshot = null;
    library = null;
    importState = null;
    link = null;
    block = next;
  }

  /** True once "Use here" was pressed: a second press must not start a second Worker. */
  let takingOver = false;

  async function takeOver(): Promise<void> {
    if (takingOver) return;
    takingOver = true;
    await guard?.takeOver();
    run();
  }

  function onMessage(m: FromWorker): void {
    switch (m.type) {
      case 'snapshot':
        receive(m.snapshot);
        break;
      case 'effect':
        void runEffect(m.effect);
        break;
      case 'library':
        // The files the back-fill reads are going.
        if (m.dir !== libraryDir) backfill?.abort();
        libraryDir = m.dir;
        break;
      case 'backfill':
        startBackfill(m.items);
        break;
      case 'import':
        // A library just came in: from now on there is something to lose, so the browser is asked to keep it.
        if (importRunning(importState) && (m.state === null || m.state.kind === 'noLibraryData'))
          void keepData();
        importState = m.state;
        break;
      case 'link':
        link = m.status;
        break;
      case 'syncFailed':
        syncRefused = m.error;
        break;
      case 'storageBusy':
        // The Worker waits for the tab that lost the lock to let go of the files; Loading stays.
        break;
      case 'fatal':
        stop({ message: t('web_failed', m.message), action: 'reload' });
        break;
    }
  }

  /** How deep each screen that moves on a screen change is: going deeper is forward, coming up is back. */
  const depth: Record<string, number> = {
    Library: 0,
    Search: 1,
    Settings: 1,
    Licenses: 2,
  };
  const screenOf = (s: Snapshot) => (s.viewer !== null ? 'Viewer' : s.screen.type);

  /** The library's sections the side menu picks among, which cross-fade (W1, #214). */
  const MENU_SECTIONS = ['all', 'recent', 'favorites', 'sets'];
  const isSet = (key: string) => key.startsWith('set:');

  /**
   * How the page moves from [from] to [to]: null when it stays or either is not a screen that moves. A score comes
   * over the screen it opens from and goes away the same way; so does a set, beside the side menu (W1, #214).
   */
  function travel(from: Snapshot | null, to: Snapshot): ScreenMotion | null {
    if (from === null) return null;
    const [a, b] = [screenOf(from), screenOf(to)];
    if (a !== b && b === 'Viewer') return 'over';
    if (a !== b && a === 'Viewer') return 'away';
    if (a === 'Library' && b === 'Library') {
      const [was, now] = [from.section_key, to.section_key];
      if (was === now) return null;
      if (!isSet(was) && isSet(now)) return 'over-content';
      if (isSet(was) && now === 'sets') return 'away-content';
      return MENU_SECTIONS.includes(now) ? 'fade' : null;
    }
    const [da, db] = [depth[a], depth[b]];
    if (da === undefined || db === undefined || a === b) return null;
    return db < da ? 'back' : 'forward';
  }

  /** The snapshot a screen change will show once the old screen is captured; later ones replace it. */
  let arriving: Snapshot | null = null;

  /** Shows [next], with a screen change when it goes to another screen. */
  function receive(next: Snapshot): void {
    if (arriving !== null) {
      arriving = next;
      return;
    }
    const direction = travel(snapshot, next);
    if (direction === null) {
      show(next);
      return;
    }
    arriving = next;
    screenChange(() => {
      const shown = arriving;
      arriving = null;
      if (shown === null) return;
      show(shown);
      // The transition captures the new screen once this returns: Svelte puts it in the page now.
      flushSync();
    }, direction).catch((error: unknown) =>
      console.warn('notae: the screen change failed:', error),
    );
  }

  function show(next: Snapshot): void {
    fromSearch = snapshot?.screen.type === 'Search' && next.screen.type === 'Library';
    snapshot = next;
    if (!next.show_tour) {
      // Past Loading and Setup (where the core never shows the tour), false is the core's own record: it has the
      // finished tour, whichever page finished it. About's Show the tour brings it back.
      const recorded = next.screen.type !== 'Loading' && next.screen.type !== 'Setup';
      if (recorded && tourUnstored) keepTourUnstored(false);
      tourFinished = false;
    } else if (tourUnstored && !tourFinished) {
      // Finished in a page that went before its Worker had read it.
      tourFinished = true;
      dispatch({ type: 'TourFinished' });
    }
    if (library === null && next.screen.type === 'Library') warmPdfjs();
    library = keptLibrary(library, next);
    chooseLanguage(next.language);
    const syncShown = next.screen.type === 'Settings' || next.screen.type === 'Setup';
    if (next.sync.phase !== 'Off' || !syncShown) syncRefused = null;
    keepThumbnails(thumbnailNames([next, library]));
  }

  function readTourUnstored(): boolean {
    try {
      return localStorage.getItem(TOUR_UNSTORED_KEY) !== null;
    } catch {
      return false; // no storage: a reload may show the tour again
    }
  }

  function keepTourUnstored(unstored: boolean): void {
    tourUnstored = unstored;
    try {
      if (unstored) localStorage.setItem(TOUR_UNSTORED_KEY, '1');
      else localStorage.removeItem(TOUR_UNSTORED_KEY);
    } catch (error) {
      console.warn('notae: cannot keep the finished tour in the browser:', error);
    }
  }

  /** The first score in [box] that is on the screen, with its top on the screen. */
  function firstScoreOnScreen(box: HTMLElement | undefined): { id: string; top: number } | null {
    for (const score of box?.querySelectorAll<HTMLElement>('[data-selection-id]') ?? []) {
      const { top, bottom } = score.getBoundingClientRect();
      const id = score.dataset.selectionId;
      if (bottom > 0 && id !== undefined) return { id, top };
    }
    return null;
  }

  /** Shows Notae in the language of the setting [tag]: '' follows the browser. */
  function chooseLanguage(tag: string): void {
    applyLanguage(tag === 'en' || tag === 'pl' ? tag : '');
  }

  $effect(() => {
    document.documentElement.lang = language();
  });

  /** The thumbnails the snapshots [shown] can show. */
  function thumbnailNames(shown: (Snapshot | null)[]): Set<string> {
    const rows = shown.flatMap((s) =>
      s === null ? [] : s.selection === null ? s.rows : [...s.rows, s.selection.row],
    );
    return new Set(rows.flatMap((row) => (row.thumbnail === null ? [] : [row.thumbnail])));
  }

  /** Reads the text and draws the thumbnails of [items], in place of a back-fill already running. */
  function startBackfill(items: Backfill[]): void {
    backfill?.abort();
    backfill = null;
    const dir = libraryDir;
    const to = client;
    if (items.length === 0 || dir === null || to === null) return;
    const controller = new AbortController();
    backfill = controller;
    const library = opfsDir('notae-library');
    void runBackfill(
      items,
      {
        readFile: async (path) => (await library).read(`${dir}/${path}`),
        open: (path) => openScore(dir, path),
        storeTexts: (texts) => to.send({ type: 'storeTexts', texts }),
        storeThumbnail: (noteKey, png) => to.send({ type: 'storeThumbnail', noteKey, png }),
        tried: (keys) => to.send({ type: 'backfillTried', keys }),
        // While a score is open, a scan runs or the library is being replaced or updated.
        paused: () =>
          snapshot?.viewer !== null ||
          snapshot.banner.busy ||
          importRunning(importState) ||
          link?.result === 'waiting',
      },
      controller.signal,
    ).finally(() => {
      if (backfill === controller) backfill = null;
    });
  }

  function importZip(file: File): void {
    fromFolder = false;
    client?.send({ type: 'importZip', file });
  }

  /** Sends [chosen]: a ZIP file or a folder. */
  function importPicked(picked: File | FileSystemDirectoryHandle): void {
    if (picked instanceof File) importZip(picked);
    else {
      fromFolder = true;
      client?.send({ type: 'importFolder', folder: picked });
    }
  }

  /** A folder picked in the Library sheet; with a library open it replaces it only once the user says so. */
  function folderChosen(folder: FileSystemDirectoryHandle): void {
    librarySheet = false;
    if (libraryDir === null || snapshot?.screen.type === 'Setup') {
      importPicked(folder);
      return;
    }
    chosen = folder;
    replaceDialog.showModal();
  }

  /** The folder picker failed (not cancelled): shown as an import that could not be read. */
  function folderFailed(error: unknown): void {
    librarySheet = false;
    fromFolder = true;
    importState = { kind: 'failed', reason: 'unreadable', detail: String(error) };
  }

  /** Opens the file chooser; with a library open, the chosen ZIP replaces it only once the user says so. */
  function chooseZip(): void {
    librarySheet = false;
    fileInput.value = '';
    fileInput.click();
  }

  function zipChosen(): void {
    const file = fileInput.files?.[0];
    if (file === undefined) return;
    // Without a library there is nothing to replace; from any other screen the user is asked.
    if (libraryDir === null || snapshot?.screen.type === 'Setup') {
      importZip(file);
      return;
    }
    chosen = file;
    replaceDialog.showModal();
  }

  function replace(): void {
    const picked = chosen;
    closeDialog(replaceDialog);
    if (picked !== null) importPicked(picked);
  }

  function downloadLink(url: string, keepUpdated: boolean): void {
    librarySheet = false;
    client?.send({ type: 'downloadLink', url, keepUpdated });
  }

  function dispatch(action: Action): void {
    // The core answers ImportRequested with PickImportFile, but Safari opens a file picker only in
    // the click that asks for it, not after a round trip to the Worker: it opens here, in the click.
    if (action.type === 'ImportRequested') {
      importInput.value = '';
      importInput.click();
    }
    client?.send({ type: 'dispatch', action });
  }

  /** The key goes to a field being typed in; a checkbox, a radio button or a slider takes no text. */
  const typing = (target: EventTarget | null) =>
    target instanceof HTMLElement &&
    (target.isContentEditable ||
      target.matches(
        'input:not([type=checkbox], [type=radio], [type=range], [type=button]), textarea, select',
      ));

  /**
   * The one search: Ctrl K or ⌘K, and / when nothing is being typed, open Search from the library and put the
   * keyboard in its field; on Search they are kept from the browser.
   */
  function keyDown(event: KeyboardEvent): void {
    const slash = event.key === '/' && !event.ctrlKey && !event.metaKey && !event.altKey;
    const k = (event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k';
    if (!(slash || k) || (slash && typing(event.target))) return;
    if (document.querySelector('dialog[open]') !== null) return;
    const screen = snapshot?.screen.type;
    if (snapshot?.viewer !== null || (screen !== 'Library' && screen !== 'Search')) return;
    event.preventDefault();
    if (screen === 'Library') dispatch({ type: 'OpenSearch' });
    else document.querySelector<HTMLInputElement>('main.search input[type="search"]')?.focus();
  }

  /**
   * Back in the tab: the Worker checks the link if an hour has passed, and syncs if a few minutes have. Leaving it:
   * what the Worker wrote goes to the disk now.
   */
  function visibilityChanged(): void {
    if (document.visibilityState !== 'visible') {
      client?.send({ type: 'flush' });
      return;
    }
    client?.send({ type: 'checkLink', manual: false });
    client?.send({ type: 'syncForeground' });
  }

  function linkErrorText(reason: (ImportState & { kind: 'linkFailed' })['reason']): string {
    switch (reason) {
      case 'offline':
        return t('link_error_offline');
      case 'not_zip':
        return t('link_error_not_zip');
      case 'no_space':
        return t('zip_error_no_space');
      case 'http':
        return t('link_error_http');
    }
  }

  function importText(state: ImportState): string {
    switch (state.kind) {
      case 'unpacking':
        return t('zip_unpacking', state.name);
      case 'downloading':
        return t('link_downloading', state.name);
      case 'noLibraryData':
        return t('zip_no_sidecar');
      case 'linkFailed':
        return linkErrorText(state.reason);
      case 'failed':
        switch (state.reason) {
          case 'not_zip':
            return t('zip_error_not_zip');
          case 'no_pdfs':
            return t(fromFolder ? 'web_folder_error_no_pdfs' : 'zip_error_no_pdfs');
          case 'no_space':
            return t('zip_error_no_space');
          case 'unreadable':
            return t(
              fromFolder ? 'web_folder_error_unreadable' : 'zip_error_unreadable',
              state.detail ?? '',
            );
        }
    }
  }

  const importRunning = (state: ImportState | null) =>
    state?.kind === 'unpacking' || state?.kind === 'downloading';

  const importFailed = (state: ImportState | null) =>
    state?.kind === 'failed' || state?.kind === 'linkFailed';

  function chooseAnother(): void {
    closeImport();
    chooseZip();
  }

  function openInBrowser(url: string): void {
    closeImport();
    window.open(url, '_blank', 'noopener');
  }

  function tryAgain(url: string, keepUpdated: boolean): void {
    closeImport();
    downloadLink(url, keepUpdated);
  }

  // Before the screens change, so the page is still the library's; after, the library is shown and put back.
  /** What had the keyboard in the library as it went away (a score, Start, the Settings button), to give it back. */
  let opener: HTMLElement | null = null;

  $effect.pre(() => {
    if (libraryShown) return;
    placeOfLibrary = window.scrollY;
    scoreAtPlace = firstScoreOnScreen(untrack(() => keptBox));
    libraryAway = true;
    const active = document.activeElement;
    opener =
      active instanceof HTMLElement && untrack(() => keptBox)?.contains(active) === true
        ? active
        : null;
  });

  $effect(() => {
    if (!libraryShown || !libraryAway) return;
    libraryAway = false;
    if (placeOfLibrary !== 0) {
      window.scrollTo(0, placeOfLibrary);
      const at = scoreAtPlace;
      const score =
        at && untrack(() => keptBox)?.querySelector(`[data-selection-id="${CSS.escape(at.id)}"]`);
      if (at && score) window.scrollBy(0, score.getBoundingClientRect().top - at.top);
    }
    placeOfLibrary = 0;
    scoreAtPlace = null;
    // The screen that had the keyboard is gone: open details get it back, as when they opened; else what opened it.
    const from = opener;
    opener = null;
    if (document.activeElement !== document.body) return;
    const details = untrack(() => keptBox)?.querySelector<HTMLElement>('section.details');
    (details ?? (from?.isConnected === true ? from : null))?.focus();
  });

  $effect.pre(() => {
    if (viewerOpen && untrack(() => snapshot?.screen.type) === 'Search')
      placeOfSearch = window.scrollY;
  });

  $effect(() => {
    if (viewerOpen || placeOfSearch === 0) return;
    if (untrack(() => snapshot?.screen.type) === 'Search') window.scrollTo(0, placeOfSearch);
    placeOfSearch = 0;
  });

  /** Closes the import's dialog, fading it out (closeDialog()). */
  function closeImport(): void {
    if (importDialog !== undefined) closeDialog(importDialog);
  }

  // Before the page changes, so the dialog fades out with what it said.
  $effect.pre(() => {
    if (importState === null && importDialog?.open === true) closeDialog(importDialog);
  });

  $effect(() => {
    if (importDialog === undefined) return;
    if (importState !== null && !importDialog.open) importDialog.showModal();
    // The dialog opened without a button, so the keyboard is on the dialog itself until its first one, Close, comes.
    if (!importRunning(importState)) importDialog.querySelector('button')?.focus();
  });

  async function runEffect(effect: Effect): Promise<void> {
    switch (effect.type) {
      case 'OpenUrl':
        window.open(effect.url, '_blank', 'noopener');
        break;
      case 'OpenPdf':
        // Only with "open scores in the system app": the browser's own PDF viewer.
        try {
          if (libraryDir === null) throw new Error('no library');
          window.open(await pdfUrl(libraryDir, effect.relative_path), '_blank', 'noopener');
          client?.send({ type: 'pdfOpened', error: null });
        } catch (error) {
          client?.send({ type: 'pdfOpened', error: { type: 'Platform', detail: String(error) } });
        }
        break;
      case 'PickLibraryRoot':
        librarySheet = true;
        break;
      case 'WriteExport':
        try {
          download(exportFile(effect));
          client?.send({ type: 'fileWritten', error: null });
        } catch (error) {
          client?.send({ type: 'fileWritten', error: String(error) });
        }
        break;
      case 'PickImportFile':
        // Already open: dispatch opened it with ImportRequested.
        break;
      case 'ShareSet':
        await shareSet(effect);
        break;
      case 'ShareScores': {
        const dir = libraryDir;
        if (dir === null) break;
        try {
          await shareScores(effect, (path) => scoreFile(dir, path));
        } catch (error) {
          console.warn('notae: cannot share the scores:', error);
        }
        break;
      }
      case 'ApplyLanguage':
        chooseLanguage(effect.tag);
        break;
      default:
        console.warn('notae: not on the web yet', effect.type);
    }
  }

  async function importChosen(): Promise<void> {
    const file = importInput.files?.[0];
    if (file === undefined) return;
    try {
      client?.send({ type: 'importFileRead', text: await file.text() });
    } catch (error) {
      client?.send({ type: 'importFileFailed', detail: String(error) });
    }
  }

  async function pdfUrl(dir: string, relativePath: string): Promise<string> {
    const file = await scoreFile(dir, relativePath);
    return URL.createObjectURL(new Blob([file], { type: 'application/pdf' }));
  }

  void open();
</script>

{#if block !== null}
  <!-- Keyed: a new block gets a button that was not pressed yet. -->
  {#key block}
    <Blocked
      title={block.title ?? null}
      message={block.message}
      action={block.action === 'take_over'
        ? t('web_take_over')
        : block.action === 'reload'
          ? t('web_reload')
          : null}
      onAction={block.action === 'take_over' ? takeOver : () => location.reload()}
    />
  {/key}
{:else if snapshot === null || snapshot.screen.type === 'Loading'}
  <Loading />
{:else if snapshot.screen.type === 'Setup'}
  {#if client !== null}
    <Setup
      setup={snapshot.screen.setup}
      sync={snapshot.sync}
      {syncRefused}
      syncHost={client}
      onChoose={chooseZip}
      onFolder={folderChosen}
      onFolderFailed={folderFailed}
      onDownload={downloadLink}
    />
  {/if}
{:else}
  {#if library !== null}
    <div
      class="kept"
      bind:this={keptBox}
      class:away={!libraryShown}
      inert={!libraryShown || tourShown}
      aria-hidden={libraryShown ? undefined : 'true'}
    >
      <Library
        bind:this={libraryView}
        snapshot={library}
        send={dispatch}
        onLibrary={() => (librarySheet = true)}
        {fromSearch}
        dir={libraryShown ? libraryDir : null}
      />
    </div>
  {/if}
  {#if snapshot.viewer !== null}
    <Viewer
      viewer={snapshot.viewer}
      layout={snapshot.layout}
      dir={libraryDir}
      send={dispatch}
      onLibrary={() => (librarySheet = true)}
    />
  {:else if snapshot.screen.type === 'Search'}
    <Search {snapshot} send={dispatch} />
  {:else if snapshot.screen.type === 'Licenses'}
    <Licenses send={dispatch} />
  {:else if client !== null && snapshot.screen.type === 'Settings'}
    <Settings
      bind:this={settingsView}
      {snapshot}
      send={dispatch}
      library={{
        link,
        check: () => client?.send({ type: 'checkLink', manual: true }),
        stop: () => client?.send({ type: 'stopLink' }),
        chooseZip,
        folder: folderChosen,
        folderFailed,
        download: downloadLink,
      }}
      syncHost={client}
      {syncRefused}
    />
  {/if}
  {#if tourShown}
    <Tour
      send={(action) => {
        if (action.type === 'TourFinished') {
          tourFinished = true;
          keepTourUnstored(true);
        }
        dispatch(action);
      }}
    />
  {/if}
{/if}
{#if block === null && (snapshot?.screen.type === 'Library' || snapshot?.screen.type === 'Search' || snapshot?.screen.type === 'Settings')}
  <LibrarySheet
    open={librarySheet}
    name={snapshot.settings.library_name}
    {link}
    rescanEnabled={snapshot.rescan_enabled}
    onClose={() => (librarySheet = false)}
    onCheck={() => client?.send({ type: 'checkLink', manual: true })}
    onStop={() => client?.send({ type: 'stopLink' })}
    onRescan={() => dispatch({ type: 'Rescan' })}
    onChoose={chooseZip}
    onFolder={folderChosen}
    onFolderFailed={folderFailed}
    onDownload={downloadLink}
  />
{/if}

{#if block === null && snapshot !== null && snapshot.viewer === null}
  {#if snapshot.screen.type === 'Library' || snapshot.screen.type === 'Search' || snapshot.screen.type === 'Settings'}
    <Banner banner={snapshot.banner} send={dispatch} />
    <CoreDialogs {snapshot} send={dispatch} />
  {/if}
{/if}

<UpdatePrompt />

<svelte:document onvisibilitychange={visibilityChanged} />
<svelte:window onkeydown={keyDown} onpagehide={() => client?.send({ type: 'flush' })} />

<input
  bind:this={fileInput}
  type="file"
  accept=".zip,.ntz,application/zip"
  hidden
  onchange={zipChosen}
/>

<input
  bind:this={importInput}
  type="file"
  accept=".json,.notae-set,application/json"
  hidden
  onchange={importChosen}
/>

<dialog
  bind:this={replaceDialog}
  oncancel={(event) => {
    event.preventDefault();
    closeDialog(replaceDialog);
  }}
  onclose={() => (chosen = null)}
>
  <h2>{t('zip_replace_question', chosen?.name ?? '')}</h2>
  <p class="message">{t('zip_replace_detail')}</p>
  <div class="actions">
    <button type="button" class="text" onclick={() => closeDialog(replaceDialog)}>
      {t('set_cancel')}
    </button>
    <button type="button" class="primary" onclick={replace}>{t('zip_replace')}</button>
  </div>
</dialog>

<dialog
  bind:this={importDialog}
  aria-busy={importRunning(importState) ? true : undefined}
  oncancel={(event) => {
    event.preventDefault();
    if (!importRunning(importState)) closeImport();
  }}
  onclose={() => (importState = null)}
>
  {#if importState !== null}
    <p class="message" role={importFailed(importState) ? 'alert' : 'status'}>
      {importText(importState)}
    </p>
    {#if importState.kind === 'downloading'}
      <TransferProgress read={importState.read} total={importState.total} />
    {:else if importState.kind === 'noLibraryData'}
      <div class="actions">
        <button type="button" class="text" onclick={() => closeImport()}>
          {t('dismiss')}
        </button>
      </div>
    {:else if importState.kind === 'failed'}
      <div class="actions">
        <button type="button" class="text" onclick={() => closeImport()}>
          {t('dismiss')}
        </button>
        <button type="button" class="primary" onclick={chooseAnother}>
          {t('zip_choose_another')}
        </button>
      </div>
    {:else if importState.kind === 'linkFailed'}
      {@const failed = importState}
      <div class="actions">
        <button type="button" class="text" onclick={() => closeImport()}>
          {t('dismiss')}
        </button>
        {#if failed.reason === 'not_zip'}
          <!-- A cloud drive's sharing page, not the file: the browser can download it. -->
          <button type="button" class="primary" onclick={() => openInBrowser(failed.url)}>
            {t('zip_open_browser')}
          </button>
        {:else}
          <button
            type="button"
            class="primary"
            onclick={() => tryAgain(failed.url, failed.keepUpdated)}
          >
            {t('link_try_again')}
          </button>
        {/if}
      </div>
    {/if}
  {/if}
</dialog>

<style>
  /* The library under another screen: kept, but neither drawn nor laid out, and out of the page's height. Safari still
     counts what is in it as visible (checkVisibility()), so it is aria-hidden as well as inert. */
  .kept.away {
    content-visibility: hidden;
  }
  @supports not (content-visibility: hidden) {
    .kept.away {
      display: none;
    }
  }
</style>
