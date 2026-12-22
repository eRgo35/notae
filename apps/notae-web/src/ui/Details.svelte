<script module lang="ts">
  /** Each score's page count by its generation folder and path, read once: reading it opens the score's PDF. */
  // eslint-disable-next-line svelte/prefer-svelte-reactivity -- a cache, not state anything shows
  const pageCounts = new Map<string, number>();
</script>

<script lang="ts">
  // The chosen score (DetailsScreen.kt, W1's details pane): Back, the previous and next scores, the star, Add to set
  // and Edit details; its first page, paged through the score when its file is at hand; its number, title and
  // composer, Open score and in a set Remove from set; its score note and in a set its set note; then its tags and
  // file and what is wrong with it.
  import type { PDFDocumentProxy } from 'pdfjs-dist';
  import { untrack } from 'svelte';
  import type { Action, Selection } from '../lib/core/types';
  import { rowStatusText } from '../lib/format';
  import { motion } from '../lib/motion';
  import { t } from '../lib/i18n';
  import { openScore } from '../lib/pdf';
  import Icon from './Icon.svelte';
  import NoteBlocks from './NoteBlocks.svelte';
  import PageCanvas from './PageCanvas.svelte';
  import Thumb from './Thumb.svelte';

  let {
    selection,
    send,
    setName = null,
    dir = null,
    onPick,
  }: {
    selection: Selection;
    send: (action: Action) => void;
    /** The open set's name, when the score was chosen in a set. */
    setName?: string | null;
    /** The library's generation folder: with it the first page pages through the score. */
    dir?: string | null;
    /** Select (Android's TalkBack "Select"): starts picking scores with this one, the keyboard's way in. */
    onPick?: () => void;
  } = $props();

  let region = $state<HTMLElement>();
  let body = $state<HTMLElement>();
  /**
   * The score the body draws (#214, as the Android app's #200): another score chosen fades this one out, then the new
   * one in, each over Short, so the two never show together; the bar above stays still and follows the choice at once.
   * Another change to the same score (its star, say) redraws it in place; a score chosen while one fades takes its turn
   * from where the fade is.
   */
  let shown = $state.raw(untrack(() => selection));
  const chosen = $derived(selection.row.selection_id);
  const drawn = $derived(shown.row.selection_id === chosen ? selection : shown);
  $effect(() => {
    const id = chosen;
    const element = body;
    if (element === undefined) return;
    let live = true;
    const fade = (to: number): Promise<unknown> => {
      const from = Number(getComputedStyle(element).opacity);
      if (from === to) return Promise.resolve();
      return element.animate([{ opacity: from }, { opacity: to }], {
        duration: motion.short * Math.abs(to - from),
        easing: 'linear',
        fill: 'forwards',
      }).finished;
    };
    void (async () => {
      if (untrack(() => shown.row.selection_id) !== id) {
        await fade(0);
        if (!live) return;
        shown = untrack(() => selection);
      }
      await fade(1);
    })().catch(() => {});
    return () => {
      live = false;
    };
  });
  const row = $derived(drawn.row);
  /** The score's file: each snapshot brings a new row, but the preview follows the file alone. */
  const path = $derived(row.relative_path);
  const status = $derived(rowStatusText(row.status));

  // The keyboard goes to the details when they open.
  $effect(() => region?.focus());

  /** How wide the page is drawn, in CSS pixels. */
  const PAGE_WIDTH = 240;
  /**
   * Once the press under way on the body, if any, has ended and clicked: the row that pages through the score comes in
   * above Open score, and moved it away from under the press, which then opened nothing (#245).
   */
  let pressEnded: Promise<unknown> = Promise.resolve();
  function pressStart(): void {
    pressEnded = new Promise((resolve) => {
      const ended = () => {
        window.removeEventListener('pointerup', ended);
        window.removeEventListener('pointercancel', ended);
        setTimeout(resolve);
      };
      window.addEventListener('pointerup', ended);
      window.addEventListener('pointercancel', ended);
    });
  }

  /** How many pages the score has, once its PDF was read. */
  let pages = $state<number | null>(null);
  /** The page shown, from 0; the first is the thumbnail, drawn already. */
  let shownPage = $state(0);
  const paging = $derived(shownPage > 0);
  /** The score's PDF, open only while a page after the first is shown. */
  let doc = $state.raw<PDFDocumentProxy | null>(null);
  let pageHeight = $state(PAGE_WIDTH * 1.3);

  // Each score's page count, from its PDF opened and closed at once: an open document holds a pdf.js worker, and the
  // details stay open under the scores for as long as one is chosen.
  $effect(() => {
    const folder = dir;
    void path;
    shownPage = 0;
    pages = null;
    if (folder === null) return;
    const known = pageCounts.get(`${folder}/${path}`);
    if (known !== undefined) {
      pages = known;
      return;
    }
    let live = true;
    openScore(folder, path).then(
      (pdf) => {
        pageCounts.set(`${folder}/${path}`, pdf.numPages);
        void pressEnded.then(() => {
          if (live) pages = pdf.numPages;
        });
        void pdf.loadingTask.destroy().catch(() => {});
      },
      // A score that does not open keeps its first page alone.
      () => {},
    );
    return () => {
      live = false;
    };
  });

  // Paging through the score keeps its PDF open, until the first page is back or another score is chosen.
  $effect(() => {
    const folder = dir;
    if (!paging || folder === null) return;
    let live = true;
    let opened: PDFDocumentProxy | null = null;
    openScore(folder, path).then(
      (pdf) => {
        opened = pdf;
        if (live) doc = pdf;
        else void pdf.loadingTask.destroy().catch(() => {});
      },
      () => {},
    );
    return () => {
      live = false;
      doc = null;
      void opened?.loadingTask.destroy().catch(() => {});
    };
  });

  $effect(() => {
    if (doc === null || shownPage === 0) return;
    let live = true;
    doc.getPage(shownPage + 1).then(
      (page) => {
        const { width, height } = page.getViewport({ scale: 1 });
        if (live) pageHeight = (PAGE_WIDTH * height) / width;
      },
      // The document closed while the page loaded: paged back, or another score chosen.
      () => {},
    );
    return () => {
      live = false;
    };
  });

  // The body's buttons act on the score chosen, as the bar's do: while the score before fades out, its row is still the
  // one drawn, and a set piece's row is refused once the section has changed.
  const open = () =>
    send({
      type: 'OpenPdf',
      relative_path: selection.row.relative_path,
      note_key: selection.row.note_key,
      item_id: selection.row.item_id,
    });
</script>

<section class="details" aria-label={t('score_details')} tabindex="-1" bind:this={region}>
  <div class="bar">
    <button
      type="button"
      class="icon"
      aria-label={t('details_back')}
      onclick={() => send({ type: 'ClearSelection' })}
    >
      <Icon name="close" />
    </button>
    <button
      type="button"
      class="icon"
      aria-label={t('details_previous')}
      title={t('details_previous')}
      disabled={selection.previous === null}
      onclick={() =>
        selection.previous !== null &&
        send({ type: 'SelectScore', selection_id: selection.previous })}
    >
      <Icon name="up" />
    </button>
    <button
      type="button"
      class="icon"
      aria-label={t('details_next')}
      title={t('details_next')}
      disabled={selection.next === null}
      onclick={() =>
        selection.next !== null && send({ type: 'SelectScore', selection_id: selection.next })}
    >
      <Icon name="down" />
    </button>
    <span class="tools">
      <button
        type="button"
        class="icon star"
        aria-pressed={selection.row.favorite}
        aria-label={t(selection.row.favorite ? 'score_remove_favorite' : 'score_add_favorite')}
        title={t(selection.row.favorite ? 'score_remove_favorite' : 'score_add_favorite')}
        onclick={() => send({ type: 'ToggleFavorite', note_key: selection.row.note_key })}
      >
        <Icon name={selection.row.favorite ? 'star-filled' : 'star'} />
      </button>
      <button
        type="button"
        class="icon"
        aria-label={t('score_add_to_set')}
        title={t('score_add_to_set')}
        onclick={() => send({ type: 'AddToSet', note_key: selection.row.note_key })}
      >
        <Icon name="sets" />
      </button>
      <button
        type="button"
        class="icon"
        aria-label={t('score_edit_details')}
        title={t('score_edit_details')}
        onclick={() => send({ type: 'EditMetadata', note_key: selection.row.note_key })}
      >
        <Icon name="edit" />
      </button>
      {#if onPick !== undefined}
        <button
          type="button"
          class="icon"
          aria-label={t('selection_select')}
          title={t('selection_select')}
          onclick={onPick}
        >
          <Icon name="check" />
        </button>
      {/if}
    </span>
  </div>
  <div class="body" bind:this={body} onpointerdowncapture={pressStart}>
    <div class="preview">
      <!-- A double click on the page opens the score, as on its tile. -->
      <div class="page" style:width="{PAGE_WIDTH}px" ondblclick={open} role="presentation">
        {#if doc !== null && shownPage > 0}
          {#key shownPage}
            <PageCanvas
              {doc}
              number={shownPage + 1}
              w={PAGE_WIDTH}
              h={pageHeight}
              label={t('viewer_page_description', shownPage + 1, doc.numPages)}
            />
          {/key}
        {:else}
          <span class="first"><Thumb name={row.thumbnail} /></span>
        {/if}
      </div>
      {#if pages !== null && pages > 1}
        <div class="paging">
          <button
            type="button"
            class="icon"
            aria-label={t('web_previous_page')}
            disabled={shownPage === 0}
            onclick={() => (shownPage -= 1)}
          >
            <Icon name="previous" />
          </button>
          <span class="muted" aria-live="polite">
            {t('viewer_page_description', shownPage + 1, pages)}
          </span>
          <button
            type="button"
            class="icon"
            aria-label={t('web_next_page')}
            disabled={shownPage === pages - 1}
            onclick={() => (shownPage += 1)}
          >
            <Icon name="next" />
          </button>
        </div>
      {/if}
    </div>
    <div class="names">
      {#if row.number !== null}<p class="number">{t('details_number', row.number)}</p>{/if}
      <h2>{row.title}</h2>
      {#if row.composer !== null}<p class="muted">{row.composer}</p>{/if}
    </div>
    <div class="actions-row">
      <button type="button" class="primary" onclick={open}>{t('score_open')}</button>
      {#if row.item_id !== null}
        <button
          type="button"
          class="tonal"
          onclick={() => {
            const item_id = selection.row.item_id;
            if (item_id !== null) send({ type: 'RemoveSetItem', item_id });
          }}
        >
          <Icon name="delete" />{t('score_remove_from_set')}
        </button>
      {/if}
    </div>
    <NoteBlocks {row} {setName} {send} />
    <dl>
      <dt>{t('details_title')}</dt>
      <dd>{row.title}</dd>
      <dt>{t('details_composer')}</dt>
      <dd>{row.composer ?? ''}</dd>
      <dt>{t('details_tags')}</dt>
      <dd>{row.tags.join(', ')}</dd>
      <dt>{t('details_file')}</dt>
      <dd>
        {row.relative_path}
        {#if status !== ''}<span class="status" class:error={row.missing}>{status}</span>{/if}
      </dd>
    </dl>
  </div>
</section>

<style>
  .details {
    box-sizing: border-box;
    display: grid;
    align-content: start;
    gap: var(--space-m);
    padding: var(--space-s) var(--space-l) var(--space-l);
    background: var(--surface);
  }
  .body {
    display: grid;
    gap: var(--space-m);
  }
  .bar {
    gap: 0;
    margin: 0 calc(-1 * var(--space-s));
  }
  .tools {
    display: flex;
    margin-inline-start: auto;
  }
  button.icon:disabled {
    color: var(--text-muted);
    opacity: 0.5;
    cursor: default;
  }
  .star[aria-pressed='true'] {
    color: var(--accent);
  }
  .preview {
    display: grid;
    justify-items: center;
    gap: var(--space-xs);
    padding: var(--space-m) 0 var(--space-xs);
    border-radius: var(--radius);
    background: var(--bg);
  }
  .page {
    max-width: 100%;
    overflow: hidden;
    border-radius: 6px;
    background: var(--paper);
    box-shadow: var(--page-shadow);
  }
  .first {
    display: block;
    aspect-ratio: 1 / 1.3;
  }
  .first :global(img) {
    object-fit: contain;
  }
  .paging {
    display: flex;
    align-items: center;
    gap: var(--space-xs);
    font-size: var(--text-s);
  }
  .names {
    display: grid;
    gap: var(--space-xs);
    min-width: 0;
  }
  .names p,
  h2 {
    margin: 0;
  }
  h2 {
    font-size: 1.375rem;
    overflow-wrap: anywhere;
  }
  .number {
    color: var(--text-muted);
    font-size: 0.75rem;
  }
  .actions-row {
    display: flex;
    flex-wrap: wrap;
    gap: var(--space-s);
  }
  dl {
    display: grid;
    grid-template-columns: 6rem 1fr;
    margin: 0;
    font-size: var(--text-s);
  }
  dt,
  dd {
    padding: 11px 0;
    border-top: 1px solid var(--line);
  }
  dt {
    color: var(--text-muted);
  }
  dd {
    margin: 0;
    overflow-wrap: anywhere;
  }
  .status {
    display: block;
    color: var(--text-muted);
    font-size: var(--text-s);
  }
  .status.error {
    color: var(--error);
  }
</style>
