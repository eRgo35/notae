<script lang="ts">
  // The score viewer (ViewerScreen.kt and PageArea.kt, without drawings and notes): a bar with Back,
  // the title, where the reader is, the View menu, the set's Previous and Next piece, and Library;
  // under it the pages, turned a row at a time (one page or a pair) or scrolled. Arrow keys, Page
  // Up/Down and a tap on the outer third of either side turn; in a set, turning past the last page
  // opens the next piece, and before the first the previous one at its last page. A chant score
  // with valid page sets or a valid split shows only the pages of the stored notation. Back and
  // Escape close it through the core (installBack).
  import { untrack } from 'svelte';
  import type { PDFDocumentProxy } from 'pdfjs-dist';
  import type {
    Action,
    LayoutPrefs,
    Viewer,
    ViewerLayout,
    ViewerNotation,
    ViewerPages,
    ViewerScale,
  } from '../lib/core/types';
  import { t } from '../lib/i18n';
  import { openScore, pageSizes } from '../lib/pdf';
  import type { StringKey } from '../lib/strings.gen';
  import { notationPages, pageCssSize, resolveLook, rowsFor } from '../lib/viewer-math';
  import Icon from './Icon.svelte';
  import PageCanvas from './PageCanvas.svelte';

  let {
    viewer,
    layout,
    dir,
    send,
    onLibrary,
  }: {
    viewer: Viewer;
    layout: LayoutPrefs;
    /** The library's generation folder under `notae-library/`. */
    dir: string | null;
    send: (action: Action) => void;
    onLibrary: () => void;
  } = $props();

  /** The space between pages, in CSS pixels. */
  const GAP = 8;
  /** The View menu's percentages, as on Android. */
  const PERCENTS = [50, 75, 100, 125, 150, 200];

  /** The notations' names in the View menu and the bar. */
  const NOTATIONS: Record<ViewerNotation, StringKey> = {
    Chant: 'viewer_view_notation_chant',
    Modern: 'viewer_view_notation_modern',
    All: 'viewer_view_notation_all',
  };

  type Opened = { path: string; doc: PDFDocumentProxy; sizes: { w: number; h: number }[] };

  let opened = $state.raw<Opened | null>(null);
  /** The score did not open: it is broken, has a password, or its file is gone. */
  let failed = $state(false);
  let innerWidth = $state(0);
  let innerHeight = $state(0);
  let areaWidth = $state(0);
  let areaHeight = $state(0);
  let scrollWidth = $state(0);
  let region = $state<HTMLElement>();
  let scroller = $state<HTMLElement>();
  let menu = $state<HTMLDialogElement>();
  let viewButton = $state<HTMLButtonElement>();
  /** The first page on screen, from 0 within the part shown. */
  let page = $state(0);
  /** The piece, notation and page sets the page above belongs to; the pages show only once it is set. */
  let shownKey = $state<string | null>(null);
  /** Turning back from a piece's first page opens the previous piece at its last page. */
  let openAtEnd = false;

  // Plain values: a new snapshot of the same score keeps the document open.
  const path = $derived(viewer.row.relative_path);
  const folder = $derived(dir);

  // Opens the score; a score opened just as the viewer moves on is closed rather than left open.
  $effect(() => {
    const at = path;
    const from = folder;
    let stopped = false;
    let doc: PDFDocumentProxy | null = null;
    failed = false;
    void (async () => {
      if (from === null) throw new Error('no library folder');
      const proxy = await openScore(from, at);
      if (stopped) {
        void proxy.loadingTask.destroy().catch(() => {});
        return;
      }
      doc = proxy;
      const sizes = await pageSizes(proxy);
      if (!stopped) opened = { path: at, doc: proxy, sizes };
    })().catch((failure: unknown) => {
      if (stopped) return;
      console.warn('notae: cannot open the score', failure);
      failed = true;
    });
    return () => {
      stopped = true;
      opened = null;
      void doc?.loadingTask.destroy().catch(() => {});
    };
  });

  const loaded = $derived(opened !== null && opened.path === path);
  const sizes = $derived(loaded ? (opened?.sizes ?? []) : []);
  /** The PDF's pages in the stored notation, or null for the whole score. */
  const part = $derived(notationPages(sizes.length, viewer, layout.viewer_notation));
  const count = $derived(part?.length ?? sizes.length);
  const looked = $derived(
    resolveLook(layout.viewer_layout, layout.viewer_pages, layout.viewer_scale, {
      width: innerWidth,
      height: innerHeight,
    }),
  );
  // Each part as a plain value, so a snapshot that leaves the look as it was changes nothing.
  const scroll = $derived(looked.scroll);
  const twoPages = $derived(looked.twoPages);
  const scaleType = $derived(looked.scale.type);
  const percent = $derived(looked.scale.type === 'Percent' ? looked.scale.value : 0);
  const look = $derived({
    scroll,
    twoPages,
    scale: (scaleType === 'Percent'
      ? { type: 'Percent', value: percent }
      : { type: scaleType }) as ViewerScale,
  });
  const rows = $derived(rowsFor(count, look.twoPages));
  const row = $derived(
    Math.max(
      0,
      rows.findIndex((r) => r.includes(page)),
    ),
  );
  // The piece on screen: the set item (a set may hold the same score twice), else the score.
  const pieceKey = $derived(
    `${viewer.row.item_id ?? viewer.row.note_key}|${layout.viewer_notation}|${JSON.stringify([viewer.chant_pages, viewer.modern_pages, viewer.modern_from_page])}`,
  );

  // A new piece, notation or page set starts at its first page, or its last after turning back.
  $effect(() => {
    const key = pieceKey;
    const ready = loaded;
    const last = rows.at(-1)?.[0] ?? 0;
    untrack(() => {
      if (!ready || key === shownKey) return;
      page = openAtEnd ? last : 0;
      openAtEnd = false;
      shownKey = key;
    });
  });

  // A turn back that did not open the previous piece leaves the next piece to open at its start.
  $effect(() => {
    void viewer;
    untrack(() => {
      if (pieceKey === shownKey) openAtEnd = false;
    });
  });

  // The keyboard goes to the viewer when it opens.
  $effect(() => region?.focus());

  /** The index in the PDF of page [index] of the part shown. */
  const pdfIndex = (index: number) => part?.[index] ?? index;

  /** The CSS size of page [index] of the part shown. */
  function sizeOf(index: number): { w: number; h: number } {
    const sides = look.twoPages ? 2 : 1;
    const points = sizes[pdfIndex(index)] ?? { w: 595, h: 842 };
    // A scroll's own scrollbar, where the system shows one, takes from the width.
    const across = look.scroll && scrollWidth > 0 ? scrollWidth : areaWidth;
    const area = { w: across - GAP * (sides - 1), h: areaHeight };
    return pageCssSize(points, area, look.scale, sides);
  }

  function beyond(by: number): void {
    if (by > 0 && viewer.has_next) send({ type: 'ViewerNext' });
    if (by < 0 && viewer.has_previous) {
      openAtEnd = true;
      send({ type: 'ViewerPrevious' });
    }
  }

  function turn(by: number): void {
    if (look.scroll) {
      turnScroll(by);
      return;
    }
    const next = row + by;
    const target = rows[next];
    if (target === undefined) beyond(by);
    else page = target[0] ?? 0;
  }

  /** The row element [index] in the scroll. */
  const rowElement = (index: number) => scroller?.children[index] as HTMLElement | undefined;

  function turnScroll(by: number): void {
    const list = scroller;
    if (list === undefined) return;
    const top = list.scrollTop;
    if (by > 0 && top + list.clientHeight >= list.scrollHeight - 1) return beyond(1);
    if (by < 0 && top <= 0) return beyond(-1);
    // Back from part way down a row goes to that row's top first.
    const partWay = by < 0 && top > (rowElement(row)?.offsetTop ?? 0) + 1;
    const next = Math.min(Math.max(partWay ? row : row + by, 0), rows.length - 1);
    list.scrollTo({ top: rowElement(next)?.offsetTop ?? 0 });
  }

  /** The row being read: the last one whose top has reached the top, or the last at the end. */
  function scrolled(): void {
    const list = scroller;
    if (list === undefined) return;
    const top = list.scrollTop;
    let index = 0;
    if (top > 0 && top + list.clientHeight >= list.scrollHeight - 1) index = rows.length - 1;
    else
      for (let i = 0; i < rows.length; i++)
        if ((rowElement(i)?.offsetTop ?? 0) <= top + GAP) index = i;
    page = rows[index]?.[0] ?? 0;
  }

  /** A new scroll starts at the page being read; scrolling on does not bring it back. */
  function scrollToPage(list: HTMLElement): void {
    const at = untrack(() => row);
    list.scrollTop = (list.children[at] as HTMLElement | undefined)?.offsetTop ?? 0;
  }

  function tapped(event: MouseEvent): void {
    const box = (event.currentTarget as HTMLElement).getBoundingClientRect();
    const x = event.clientX - box.left;
    if (x < box.width / 3) turn(-1);
    else if (x > (box.width * 2) / 3) turn(1);
  }

  function keyDown(event: KeyboardEvent): void {
    if (event.defaultPrevented || event.altKey || event.ctrlKey || event.metaKey) return;
    if (document.querySelector('dialog[open]') !== null) return;
    const target = event.target;
    if (
      target instanceof HTMLElement &&
      (target.isContentEditable || target.closest('input, textarea, select') !== null)
    )
      return;
    const by = { ArrowRight: 1, PageDown: 1, ArrowLeft: -1, PageUp: -1 }[event.key];
    if (by === undefined) return;
    event.preventDefault();
    turn(by);
  }

  /** Opens the View menu under its button, at the window's end edge. */
  function openMenu(): void {
    if (menu === undefined || viewButton === undefined) return;
    const below = viewButton.getBoundingClientRect().bottom;
    menu.style.insetBlockStart = `${below}px`;
    menu.style.maxBlockSize = `calc(100dvh - ${below}px - var(--space-m))`;
    menu.showModal();
  }

  function pick(l: ViewerLayout, p: ViewerPages, s: ViewerScale): void {
    menu?.close();
    send({ type: 'SetViewerLook', layout: l, pages: p, scale: s });
  }

  const stored = $derived({
    l: layout.viewer_layout,
    p: layout.viewer_pages,
    s: layout.viewer_scale,
  });
  const sameScale = (a: ViewerScale, b: ViewerScale) =>
    a.type === b.type && (a.type !== 'Percent' || (b.type === 'Percent' && a.value === b.value));

  const notationLabel = $derived(part === null ? null : t(NOTATIONS[layout.viewer_notation]));
  const where = $derived(
    [
      viewer.set_name !== null && viewer.set_position !== null
        ? t(
            'viewer_set_place',
            viewer.set_name,
            viewer.set_position.position,
            viewer.set_position.total,
          )
        : null,
      notationLabel,
      loaded && count > 0 ? t('viewer_page_of', page + 1, count) : null,
    ]
      .filter((part) => part !== null)
      .join(' · '),
  );
</script>

<svelte:window bind:innerWidth bind:innerHeight onkeydown={keyDown} />

<main class="viewer" tabindex="-1" bind:this={region} aria-label={viewer.row.title}>
  <header class="bar">
    <button
      type="button"
      class="icon"
      aria-label={t('viewer_back')}
      onclick={() => send({ type: 'CloseViewer' })}
    >
      <Icon name="back" />
    </button>
    <div class="heading">
      <h1>{viewer.row.title}</h1>
      {#if where !== ''}<p class="muted">{where}</p>{/if}
    </div>
    <button
      type="button"
      class="icon"
      aria-label={t('viewer_view')}
      aria-haspopup="dialog"
      bind:this={viewButton}
      onclick={openMenu}
    >
      <Icon name="view" />
    </button>
    {#if viewer.set_id !== null}
      <button
        type="button"
        class="icon"
        aria-label={t('viewer_previous_piece')}
        disabled={!viewer.has_previous}
        onclick={() => send({ type: 'ViewerPrevious' })}
      >
        <Icon name="previous" />
      </button>
      <button
        type="button"
        class="icon"
        aria-label={t('viewer_next_piece')}
        disabled={!viewer.has_next}
        onclick={() => send({ type: 'ViewerNext' })}
      >
        <Icon name="next" />
      </button>
    {/if}
    <button type="button" class="icon" aria-label={t('web_library')} onclick={onLibrary}>
      <Icon name="library" />
    </button>
  </header>

  <!-- Taps on the outer thirds turn the pages; the keyboard turns them with the arrows and Page Up/Down (keyDown). -->
  <!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions -->
  <div class="area" bind:clientWidth={areaWidth} bind:clientHeight={areaHeight} onclick={tapped}>
    {#if failed}
      <p class="error" role="alert">{t('web_viewer_cannot_open')}</p>
    {:else if loaded && opened !== null && shownKey === pieceKey && areaWidth > 0}
      {@const doc = opened.doc}
      {#if look.scroll}
        {#key `${shownKey}|${look.twoPages}`}
          <div
            class="scroll"
            bind:this={scroller}
            bind:clientWidth={scrollWidth}
            onscroll={scrolled}
            {@attach scrollToPage}
          >
            {#each rows as pages (pages[0])}
              <div class="row">
                {#each pages as index (index)}
                  {@const size = sizeOf(index)}
                  <PageCanvas
                    {doc}
                    number={pdfIndex(index) + 1}
                    w={size.w}
                    h={size.h}
                    label={t('viewer_page_description', index + 1, count)}
                    lazy
                    root={scroller}
                  />
                {/each}
              </div>
            {/each}
          </div>
        {/key}
      {:else}
        <div class="turned">
          <div class="row">
            {#each rows[row] ?? [] as index (index)}
              {@const size = sizeOf(index)}
              <PageCanvas
                {doc}
                number={pdfIndex(index) + 1}
                w={size.w}
                h={size.h}
                label={t('viewer_page_description', index + 1, count)}
              />
            {/each}
          </div>
        </div>
      {/if}
    {/if}
  </div>
</main>

<dialog
  class="menu"
  bind:this={menu}
  aria-label={t('viewer_view')}
  onclick={(event) => {
    if (event.target === menu) menu.close();
  }}
>
  {#if notationLabel !== null}
    <section aria-labelledby="view-notation">
      <h2 id="view-notation">{t('viewer_view_notation')}</h2>
      <div class="pills">
        {#each ['Chant', 'Modern', 'All'] as const as notation (notation)}
          <button
            type="button"
            class="pill"
            aria-pressed={layout.viewer_notation === notation}
            onclick={() => {
              menu?.close();
              send({ type: 'SetViewerNotation', notation });
            }}
          >
            {t(NOTATIONS[notation])}
          </button>
        {/each}
      </div>
    </section>
  {/if}
  <section aria-labelledby="view-layout">
    <h2 id="view-layout">{t('viewer_view_layout')}</h2>
    <button
      type="button"
      class="choice"
      aria-pressed={!look.scroll}
      onclick={() => pick('Pages', stored.p, stored.s)}
    >
      <span class="tick">
        {#if !look.scroll}<Icon name="check" />{/if}
      </span>
      {t('viewer_view_pages')}
    </button>
    <button
      type="button"
      class="choice"
      aria-pressed={look.scroll}
      onclick={() => pick('Scroll', stored.p, stored.s)}
    >
      <span class="tick">
        {#if look.scroll}<Icon name="check" />{/if}
      </span>
      {t('viewer_view_scroll')}
    </button>
  </section>
  <section aria-labelledby="view-on-screen">
    <h2 id="view-on-screen">{t('viewer_view_on_screen')}</h2>
    <button
      type="button"
      class="choice"
      aria-pressed={!look.twoPages}
      onclick={() => pick(stored.l, 'One', stored.s)}
    >
      <span class="tick">
        {#if !look.twoPages}<Icon name="check" />{/if}
      </span>
      {t('viewer_view_one_page')}
    </button>
    <button
      type="button"
      class="choice"
      aria-pressed={look.twoPages}
      onclick={() => pick(stored.l, 'Two', stored.s)}
    >
      <span class="tick">
        {#if look.twoPages}<Icon name="check" />{/if}
      </span>
      {t('viewer_view_two_pages')}
    </button>
  </section>
  <section aria-labelledby="view-scale">
    <h2 id="view-scale">{t('viewer_view_scale')}</h2>
    {#each [{ type: 'FitPage' }, { type: 'FitWidth' }, { type: 'FitHeight' }] as const as scale (scale.type)}
      <button
        type="button"
        class="choice"
        aria-pressed={sameScale(look.scale, scale)}
        onclick={() => pick(stored.l, stored.p, scale)}
      >
        <span class="tick">
          {#if sameScale(look.scale, scale)}<Icon name="check" />{/if}
        </span>
        {scale.type === 'FitPage'
          ? t(look.twoPages ? 'viewer_view_fit_pages' : 'viewer_view_fit_page')
          : t(scale.type === 'FitWidth' ? 'viewer_view_fit_width' : 'viewer_view_fit_height')}
      </button>
    {/each}
    <div class="pills">
      {#each PERCENTS as value (value)}
        {@const scale = { type: 'Percent', value } as const}
        <button
          type="button"
          class="pill"
          aria-pressed={sameScale(look.scale, scale)}
          onclick={() => pick(stored.l, stored.p, scale)}
        >
          {t('viewer_view_percent', value)}
        </button>
      {/each}
    </div>
  </section>
</dialog>

<style>
  .viewer {
    box-sizing: border-box;
    display: flex;
    flex-direction: column;
    height: 100dvh;
    outline: none;
  }
  .bar {
    padding: 0 var(--space-s);
  }
  .heading {
    flex: 1;
    min-width: 0;
  }
  h1 {
    margin: 0;
    font-size: var(--text-m);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .heading p {
    margin: 0;
    font-size: var(--text-s);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  button.icon:disabled {
    color: var(--text-muted);
    cursor: default;
  }
  .area {
    position: relative;
    flex: 1;
    min-height: 0;
    background: var(--field);
  }
  .area > .error {
    padding: var(--space-l);
  }
  .turned,
  .scroll {
    position: absolute;
    inset: 0;
    overflow: auto;
    scrollbar-gutter: stable;
  }
  .turned {
    display: flex;
  }
  /* Centred while it fits, scrollable from its start when it does not. */
  .turned > .row {
    margin: auto;
  }
  .row {
    display: flex;
    gap: var(--space-s);
    width: max-content;
  }
  .scroll > .row {
    margin: 0 auto var(--space-s);
  }
  dialog.menu {
    margin: 0;
    inset: auto var(--space-s) auto auto;
    width: min(20rem, calc(100vw - 2 * var(--space-s)));
    overflow: auto;
    padding: var(--space-s) 0;
    border: 1px solid var(--line);
    gap: var(--space-xs);
  }
  dialog.menu::backdrop {
    background: none;
  }
  .menu h2 {
    margin: var(--space-s) var(--space-m) var(--space-xs);
    color: var(--text-muted);
    font-size: var(--text-s);
  }
  .choice {
    display: flex;
    align-items: center;
    gap: var(--space-m);
    width: 100%;
    min-height: 48px;
    padding: 0 var(--space-m);
    border: none;
    background: none;
    color: var(--text);
    font: inherit;
    text-align: start;
    cursor: pointer;
  }
  .tick {
    display: grid;
    width: 24px;
    color: var(--accent);
  }
  .pills {
    display: flex;
    flex-wrap: wrap;
    gap: var(--space-s);
    padding: var(--space-xs) var(--space-m);
  }
  .pill {
    min-height: 48px;
    padding: 0 var(--space-m);
    border: 1px solid var(--line);
    border-radius: 24px;
    background: none;
    color: var(--text);
    font: inherit;
    cursor: pointer;
  }
  .pill[aria-pressed='true'] {
    border-color: var(--accent);
    background: var(--accent);
    color: var(--on-accent);
  }
</style>
