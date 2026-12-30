<script lang="ts">
  // The score viewer (ViewerScreen.kt and PageArea.kt): a bar with Back, the title, where the reader
  // is, the View menu, Show or Hide drawings and Draw, Notes, the set's Previous and Next piece, and
  // Library; in drawing mode the drawing tools under it (Drawing.kt `DrawToolBar`), with "In this set
  // only" on a set's piece. Marks belong to the score and show wherever it opens; with In this set only
  // on, the set item keeps its own. A drawing is saved as each change ends, so a page hidden, reloaded or closed keeps it (Android
  // saves when drawing mode ends, the piece changes, the viewer closes and on ON_STOP).
  // under it the pages, turned a row at a time (one page or a pair) or scrolled. Arrow keys, Page
  // Up/Down and a tap on the outer third of either side turn; in a set, turning past the last page
  // opens the next piece, and before the first the previous one at its last page. The browser's
  // scroll keys move a scrolled view without a click on it. A score with
  // at least two valid versions shows only the pages of the version chosen, or all of them. A score
  // with native notation can show that line by line instead, in the drawing made for the window's
  // width (the View menu's switch, for each score at first as the Native notation setting has it,
  // off for a piece with hand drawings on its PDF alone), All pages every version's lines one after another; Draw draws on
  // the lines too, whose marks are kept apart from the pages' with the width they were made on (pickLines);
  // when its file cannot be opened the PDF stays. Back and Escape close the viewer through the core
  // (installBack). On a wide window (W2) the pages' thumbnails stand beside them and the bar has Zoom, Fit, Two
  // pages and Line by line; a turn slides the new pages in (W4). A drawing with a bar map has notes on its bars
  // (#215): Note, then a tap on a bar, or holding a bar, writes one in a sheet; each has a numbered marker over its
  // bar, and Notes · N lists them, in a pane beside the lines on a wide window and in a sheet on a narrow one.
  import { flushSync, untrack } from 'svelte';
  import { MediaQuery } from 'svelte/reactivity';
  import type { PDFDocumentProxy } from 'pdfjs-dist';
  import type {
    Action,
    LayoutPrefs,
    LineFile,
    Overlay,
    Viewer,
    ViewerBarNote,
    VersionName,
    ViewerLayout,
    ViewerPages,
    ViewerScale,
  } from '../lib/core/types';
  import { language, t } from '../lib/i18n';
  import { duration, motion } from '../lib/motion';
  import {
    DrawSession,
    drawTarget,
    penColor,
    rgbOf,
    saveAction,
    type DrawTarget,
    type DrawTool,
  } from '../lib/drawing';
  import { barAt, barPlace, joinBarMaps, parseBarMap, type BarMap } from '../lib/bar-map';
  import { openScore, pageSizes, scoreFile } from '../lib/pdf';
  import type { StringKey } from '../lib/strings.gen';
  import {
    linePageWidth,
    lineRoom,
    lineScale,
    linesFiles,
    lineBlank,
    markedOn,
    notationStep,
    pageCssSize,
    pickLines,
    resolveLook,
    rowsFor,
    scoreVersions,
    shownVersion,
    tooWide,
    versionPages,
  } from '../lib/viewer-math';
  import DrawColors from './DrawColors.svelte';
  import DrawLayer from './DrawLayer.svelte';
  import Icon from './Icon.svelte';
  import LinePages from './LinePages.svelte';
  import Modal from './Modal.svelte';
  import NoteBlocks from './NoteBlocks.svelte';
  import NoteEditor from './NoteEditor.svelte';
  import PageCanvas, { drawSlots } from './PageCanvas.svelte';
  import Thumb from './Thumb.svelte';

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
  const PERCENTS = [25, 50, 75, 100, 125, 150, 200];

  /** What an arrow key scrolls by, in CSS pixels, and Space, as a part of the window: as browsers do. */
  const ARROW_STEP = 40;
  const SPACE_STEP = 0.875;

  /** From this window width the pages have their thumbnails beside them and the bar its look buttons (W2). */
  const WIDE_FROM = 960;
  /** A page thumbnail's width, in CSS pixels. */
  const THUMB_WIDTH = 84;
  /** The thumbnails draw two at a time, after the first page: they never crowd the page being read (#166). */
  const thumbSlot = drawSlots(2);

  /** How long the cue stays, as on Android. */
  const CUE_MILLIS = 1800;

  /** A version's name in the View menu and the bar. */
  const label = (name: VersionName) =>
    name.type === 'Named'
      ? name.name
      : t(name.type === 'Chant' ? 'viewer_version_chant' : 'viewer_version_modern');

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
  let areaBox = $state<HTMLElement>();
  let stripBox = $state<HTMLElement>();
  let scroller = $state<HTMLElement>();
  let menu = $state<HTMLDialogElement>();
  let viewButton = $state<HTMLButtonElement>();
  /** The first page on screen, from 0 within the part shown. */
  let page = $state(0);
  /** The piece, version and versions the page above belongs to; the pages show only once it is set. */
  let shownKey = $state<string | null>(null);
  /** Turning back from a piece's first page opens the previous piece at its last page. */
  let openAtEnd = false;

  // Plain values: a new snapshot of the same score keeps the document open.
  const path = $derived(viewer.row.relative_path);
  const folder = $derived(dir);

  /**
   * Opens the library file [at] with its pages' sizes and gives it to [onOpen]; the function returned closes it. A file
   * opened just as the viewer moves on is closed rather than left open, and a failure then no longer counts.
   */
  function holdOpen(
    from: string | null,
    at: string,
    onOpen: (file: Opened) => void,
    onFail: () => void,
  ): () => void {
    let stopped = false;
    let doc: PDFDocumentProxy | null = null;
    const close = () => void doc?.loadingTask.destroy().catch(() => {});
    void (async () => {
      if (from === null) throw new Error('no library folder');
      doc = await openScore(from, at);
      if (stopped) return close();
      const sizes = await pageSizes(doc);
      if (sizes.length === 0) throw new Error('no pages');
      if (!stopped) onOpen({ path: at, doc, sizes });
    })().catch((failure: unknown) => {
      if (stopped) return;
      console.warn('notae: cannot open', at, failure);
      onFail();
    });
    return () => {
      stopped = true;
      close();
    };
  }

  $effect(() => {
    failed = false;
    const close = holdOpen(
      folder,
      path,
      (file) => (opened = file),
      () => (failed = true),
    );
    return () => {
      opened = null;
      close();
    };
  });

  const loaded = $derived(opened !== null && opened.path === path);
  const sizes = $derived(loaded ? (opened?.sizes ?? []) : []);
  /** The score's versions, none before the PDF opened or with fewer than two valid ones. */
  const versions = $derived(scoreVersions(sizes.length, viewer));
  const labels = $derived(versions.map((version) => label(version.name)));
  /** The version on screen, by index, or null for All pages. */
  const shown = $derived(shownVersion(labels, layout.viewer_version));
  /** The PDF's pages in the version shown, or null for the whole score. */
  const part = $derived(versionPages(sizes.length, versions, shown));
  const count = $derived(part?.length ?? sizes.length);
  // Only this menu changes the look. Its own copy, not the snapshot's: a second choice made before
  // the core answers the first would send the old values back.
  let stored = $state.raw(
    untrack(() => ({
      l: layout.viewer_layout,
      p: layout.viewer_pages,
      s: layout.viewer_scale,
    })),
  );
  const looked = $derived(
    resolveLook(layout.viewer_layout, layout.viewer_pages, stored.s, {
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
  const piece = $derived(viewer.row.item_id ?? viewer.row.note_key);
  // Each score opens at Fit (W2): a zoom stays with the score it was made on, not the next one opened.
  $effect.pre(() => {
    void piece;
    untrack(() => {
      if (stored.s.type === 'Percent') pick(stored.l, stored.p, { type: 'FitPage' });
    });
  });
  // A score without versions keeps its page whatever version is chosen.
  const pieceKey = $derived(
    `${piece}|${part === null ? '' : shown}|${JSON.stringify([viewer.versions, viewer.modern_from_page])}`,
  );

  // A new piece, version or set of versions starts at its first page, or its last after turning back.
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

  const nativeOn = $derived(layout.native_notation);
  /** The piece has hand drawings on the PDF's pages, which its lines do not show, and none on the lines. */
  const handDrawn = $derived.by(() => {
    const on = markedOn(viewer.overlay);
    return on.pages && !on.lines;
  });
  // The line-by-line view. Each piece starts with it as the Native notation setting has it, off
  // with hand drawings.
  // The dark theme, again when it changes. White background is paper-white notes in it; the light theme's background
  // is already light, so there it is neither offered nor applied.
  let darkTheme = $state(matchMedia('(prefers-color-scheme: dark)').matches);
  $effect(() => {
    const query = matchMedia('(prefers-color-scheme: dark)');
    const read = () => (darkTheme = query.matches);
    query.addEventListener('change', read);
    return () => query.removeEventListener('change', read);
  });
  let whitePaper = $derived(darkTheme && layout.white_paper);

  let linesOn = $derived.by(() => {
    void piece;
    return nativeOn && !handDrawn;
  });
  /** Drawings found too wide once opened: their lines did not break. Each piece starts afresh. */
  let tooWideFiles = $derived.by((): ReadonlySet<string> => {
    void piece;
    return new Set();
  });
  // Its drawings for the version shown (linesFiles), none for a version no drawing stands for, less
  // those too wide: the next width that fits is taken, else the PDF. Not offered before the PDF
  // opened, so a PDF that cannot be opened says so.
  const lineFiles = $derived(
    loaded ? linesFiles(viewer.notes, versions.length, shown, tooWideFiles) : [],
  );
  const hasLines = $derived(lineFiles.length > 0);
  // The notes' size, a part of their printed size; the browser's zoom is in its CSS pixels already.
  const notationZoom = $derived(layout.notation_size / 100);
  /** The room for the lines: the window less One UI's side margins. */
  const room = $derived(lineRoom(innerWidth));
  /** Drawing mode: the session, where it saves (the score, or the set item's own), and what it last saved. */
  type Drawing = { draw: DrawSession; target: DrawTarget; saved: Overlay };
  let drawing = $state.raw<Drawing | null>(null);
  // The widest drawing whose lines fit the room at that size.
  const linePicks = $derived(pickLines(lineFiles, room, notationZoom, viewer.overlay));
  /** A drawing's line: its page there from 1, its size in points, and the page number its marks are kept under. */
  type Line = {
    doc: PDFDocumentProxy;
    number: number;
    w: number;
    h: number;
    mark: number;
    aspect: number;
  };
  /** The open notation files and their lines, as one strip; until they are open, the PDF stays. */
  let lines = $state.raw<{ files: { file: LineFile; count: number }[]; lines: Line[] } | null>(
    null,
  );
  /** The files wanted, as a plain value; the lines drawn on stay until that is over. */
  const linesPaths = $derived(
    drawing === null
      ? linePicks.map(({ path }) => path).join('\n')
      : (lines?.files.map(({ file }) => file.path).join('\n') ?? ''),
  );
  /** The first drawing open and its page's width in points, for the lines' size on screen. */
  const linesDrawn = $derived.by(() => {
    const file = lines?.files[0]?.file;
    const points = lines?.lines[0]?.w;
    return file === undefined || points === undefined ? null : { file, points };
  });
  /**
   * A drawing for a width is shown at the notation size, or smaller to fit the room, centred
   * (linePageWidth); an old drawing (null) keeps its cap.
   */
  const lineWidth = $derived(
    linesDrawn === null
      ? null
      : linePageWidth(linesDrawn.file, linesDrawn.points, innerWidth, notationZoom),
  );
  /** The scale the notes are shown at; null for an old drawing. */
  const shownScale = $derived(
    linesDrawn === null ? null : lineScale(linesDrawn.file, innerWidth, notationZoom),
  );
  /** The notation size a step up from [percent], shown at [scale]; null past the end or once it would show the same. */
  function largerSize(percent: number, scale: number): number | null {
    const size = notationStep(percent, true);
    if (size === null) return null;
    const file = pickLines(lineFiles, room, size / 100, viewer.overlay)[0];
    if (file === undefined) return null;
    return (lineScale(file, innerWidth, size / 100) ?? 0) > scale + 0.005 ? size : null;
  }
  let linePages = $state<LinePages>();
  /**
   * The line being read, from 0, of how many, and the piece and version it belongs to: another starts at its first
   * line, and a drawing for another width at the same part of the piece.
   */
  let read = $state.raw({ key: '', line: 0, count: 1 });
  const lineKey = $derived(`${piece}|${versions.length === 0 ? '' : shown}`);
  /** The bar map of the lines shown, read from the library; null without one, or when it is missing or malformed. */
  let bars = $state.raw<BarMap | null>(null);
  $effect(() => {
    const files = lines?.files;
    const from = folder;
    if (files === undefined || from === null) return;
    let stopped = false;
    void Promise.all(
      files.map(async ({ file, count }) => {
        if (file.bars === null) return { map: null, count };
        const text = await scoreFile(from, file.bars)
          .then((found) => found.text())
          .catch(() => '');
        return { map: parseBarMap(text), count };
      }),
    ).then((maps) => {
      if (!stopped) bars = joinBarMaps(maps);
    });
    return () => {
      stopped = true;
      bars = null;
    };
  });
  /** Note was pressed: the next tap on a bar writes a note on it. */
  let picking = $state(false);
  /** The bar whose note is being written, the note whose marker was opened, and the list of notes open. */
  let writing = $state<number | null>(null);
  let opening = $state.raw<ViewerBarNote | null>(null);
  let barListOpen = $state(false);
  let barListButton = $state<HTMLButtonElement>();
  /** Each note's marker: over the middle of its bar on the first line that has it, numbered as the list is. */
  const marks = $derived.by(() => {
    const map = bars;
    if (map === null) return [];
    return viewer.bar_notes.flatMap((note, index) => {
      const place = barPlace(map, note.bar);
      if (place === null) return [];
      return [
        {
          line: place.line,
          x: (place.from + place.to) / 2,
          number: index + 1,
          bar: note.bar,
          label: t('web_bar_note_marker', index + 1, note.bar),
        },
      ];
    });
  });
  const noteOn = (bar: number) => viewer.bar_notes.find((note) => note.bar === bar);
  const noteDate = (at: number) =>
    new Intl.DateTimeFormat(language(), { dateStyle: 'short' }).format(at);

  function pickBar(line: number, x: number): void {
    if (bars === null) return;
    picking = false;
    const bar = barAt(bars, line, x);
    if (bar !== null) writing = bar;
  }

  function showBar(bar: number): void {
    const place = bars === null ? null : barPlace(bars, bar);
    if (place !== null) linePages?.show(place.line);
  }

  function closeBarList(): void {
    barListOpen = false;
    barListButton?.focus();
  }

  // Without a bar map there is nothing to note; another piece starts without any of it open.
  $effect(() => {
    void piece;
    if (bars === null)
      untrack(() => {
        picking = false;
        writing = null;
        opening = null;
        barListOpen = false;
      });
  });
  /** A sentence over the bottom of the pages, gone after a moment. Each is a new object, so the same one again counts. */
  let cue = $state.raw<{ text: string } | null>(null);

  $effect(() => {
    const paths = linesPaths;
    if (!linesOn || paths === '') return;
    const picks = untrack(() => (drawing === null ? linePicks : []));
    const files: (Opened | null)[] = picks.map(() => null);
    const closes = picks.map((pick, at) =>
      holdOpen(
        folder,
        pick.path,
        (file) => {
          files[at] = file;
          const all = files.filter((each) => each !== null);
          if (all.length < files.length) return;
          // Held until the next drawings open, or the PDF shows.
          const wide = picks.filter((each, i) => tooWide(each, all[i]?.sizes[0]?.w ?? 0));
          if (wide.length > 0)
            tooWideFiles = new Set([
              ...untrack(() => tooWideFiles),
              ...wide.map((each) => each.path),
            ]);
          else
            lines = {
              files: picks.map((each, i) => ({ file: each, count: all[i]?.sizes.length ?? 0 })),
              lines: picks.flatMap((each, i) =>
                (all[i]?.sizes ?? []).map(({ w, h }, line) => ({
                  doc: all[i]!.doc,
                  number: line + 1,
                  w,
                  h,
                  mark: each.first_page + line,
                  aspect: h / w,
                })),
              ),
            };
        },
        () => {
          linesOn = false;
          cue = { text: t('viewer_lines_failed') };
        },
      ),
    );
    return () => {
      lines = null;
      for (const close of closes) close();
    };
  });

  // A piece that would open line by line but has hand drawings shows its PDF, and says why.
  $effect(() => {
    void piece;
    if (hasLines && untrack(() => nativeOn && handDrawn))
      untrack(() => (cue = { text: t('viewer_lines_has_drawings') }));
  });

  /** The line of [count] to open at: the one being read, at its part of the piece if there were others. */
  function startLine(count: number): number {
    if (read.key !== lineKey) return 0;
    return Math.min(count - 1, Math.round((read.line * count) / read.count));
  }

  $effect(() => {
    if (cue === null) return;
    const timer = setTimeout(() => (cue = null), CUE_MILLIS);
    return () => clearTimeout(timer);
  });

  // The keyboard goes to the viewer when it opens.
  $effect(() => region?.focus());

  /** The drawing tools in the toolbar's order. */
  const TOOLS: [DrawTool, StringKey, 'draw' | 'highlighter' | 'eraser' | 'text'][] = [
    ['pen', 'draw_pen', 'draw'],
    ['highlighter', 'draw_highlighter', 'highlighter'],
    ['eraser', 'draw_eraser', 'eraser'],
    ['text', 'draw_text', 'text'],
  ];

  /** Counts the session's changes, which are not reactive themselves. */
  let drawn = $state(0);
  let showDrawings = $state(true);
  /** A pen was seen here before the core says so. */
  let stylusReported = $state(false);
  let notesOpen = $state(false);
  let clearing = $state(false);
  /** Where the text being typed goes, and the text being asked about. */
  let textAt = $state.raw<{ page: number; x: number; y: number } | null>(null);
  let textValue = $state('');
  let deleting = $state.raw<{ page: number; index: number } | null>(null);
  const stylusSeen = $derived(layout.stylus_seen || stylusReported);
  /** Opened from a set: drawing has In this set only. */
  const onPiece = $derived(viewer.set_id !== null && viewer.row.item_id !== null);
  /** Asking before In this set only goes off. */
  let leavingSetOnly = $state(false);
  /** In this set only went off: drawing goes on on the score once a snapshot shows the score's marks. */
  let resumeOnScore = $state(false);
  /** The drawings last sent, and where (a [DrawTarget] as JSON), kept until a snapshot brings them. */
  let sent = $state.raw<{ target: string; overlay: Overlay } | null>(null);
  /** Where the snapshot's drawings are from. */
  const shownTarget = $derived(JSON.stringify(drawTarget(viewer, viewer.overlay_set_only)));
  /** The piece's drawings: what was last sent for it until the core's snapshot has it, then the snapshot's. */
  const saved = $derived(
    sent !== null && sent.target === shownTarget ? sent.overlay : viewer.overlay,
  );
  $effect(() => {
    if (sent === null || saved === viewer.overlay) return;
    // The core keeps the numbers as f32.
    const f32 = (_: string, value: unknown) =>
      typeof value === 'number' ? Math.fround(value) : value;
    const pages = (overlay: Overlay | null) => JSON.stringify(overlay?.pages ?? [], f32);
    if (pages(viewer.overlay) === pages(sent.overlay)) sent = null;
  });
  const overlay = $derived.by(() => {
    void drawn;
    return drawing?.draw.overlay() ?? saved;
  });
  const activeStroke = $derived.by(() => {
    void drawn;
    return drawing?.draw.active ?? null;
  });
  const tool = $derived.by(() => {
    void drawn;
    return drawing?.draw.tool ?? 'pen';
  });
  /** The pens' colours now; the layout's until the session has its own. */
  const colors = $derived.by(() => {
    void drawn;
    return {
      pen: drawing?.draw.penColor ?? layout.pen_color,
      highlighter: drawing?.draw.highlighterColor ?? layout.highlighter_color,
    };
  });
  /** The colours stand in the bar from here (DrawToolBar.kt's COLORS_WIDTH); under it the chosen pen opens them. */
  const colorsInBar = new MediaQuery('min-width: 760px');
  let palette = $state<HTMLElement>();
  let paletteMore = $state(false);
  /** The palette was open as the press on its button began, which closes it. */
  let paletteWasOpen = false;

  function openPalette(button: HTMLElement, more: boolean): void {
    if (palette === undefined) return;
    paletteMore = more;
    flushSync();
    palette.showPopover();
    const box = button.getBoundingClientRect();
    const left = Math.min(box.left, window.innerWidth - palette.offsetWidth - 8);
    palette.style.left = `${Math.max(8, left)}px`;
    palette.style.top = `${box.bottom + 4}px`;
  }

  /** Escape closes the open palette only, not the score under it. */
  function closePalette(event: KeyboardEvent): void {
    if (event.key !== 'Escape' || !palette?.matches(':popover-open')) return;
    event.preventDefault();
    palette.hidePopover();
  }

  /** The chosen pen's colour from now on, here and on the next score. */
  function chooseColor(rgb: number): void {
    const highlighter = tool === 'highlighter';
    const color = penColor(rgb, highlighter);
    change((draw) => {
      if (highlighter) draw.highlighterColor = color;
      else draw.penColor = color;
    });
    send({ type: 'SetDrawColor', tool: highlighter ? 'highlighter' : 'pen', color });
    if (palette?.matches(':popover-open')) palette.hidePopover();
  }

  /** A session over [overlay] in the colours last chosen. */
  function newSession(overlay: Overlay | null): DrawSession {
    const draw = new DrawSession(overlay, viewer.row.note_key);
    draw.penColor = colors.pen;
    draw.highlighterColor = colors.highlighter;
    return draw;
  }
  const marked = $derived(markedOn(saved));
  /** What is on screen, the pages or the lines, has drawings. */
  const hasMarks = $derived(lines === null ? marked.pages : marked.lines);
  const layered = $derived(drawing !== null || (showDrawings && hasMarks));

  /**
   * Sends the session's drawings to the core when they changed since it last did. Called after every change: a page
   * that is closed, reloaded or hidden keeps what was drawn, since a browser may end the Worker before it reads a
   * message sent as the page goes (Firefox does).
   */
  function save(session: Drawing | null): void {
    if (session === null) return;
    const overlay = session.draw.committed();
    if (overlay === session.saved) return;
    session.saved = overlay;
    sent = { target: JSON.stringify(session.target), overlay };
    send(saveAction(session.target, overlay));
  }

  function finishDrawing(): void {
    save(drawing);
    drawing = null;
  }

  function startDrawing(): void {
    // Lines still opening would come over the drawing: it is on the PDF then.
    if (linesOn && hasLines && lines === null) {
      cue = { text: t('viewer_lines_draw_on_pdf') };
      linesOn = false;
    }
    showDrawings = true;
    const draw = newSession(saved);
    drawing = {
      draw,
      target: drawTarget(viewer, viewer.overlay_set_only),
      saved: draw.committed(),
    };
  }

  /**
   * In this set only: on, the core copies the score's marks to the set item and later strokes go there; off (after
   * the confirmation), it deletes the item's own marks, and drawing goes on on the score's once a snapshot has them.
   */
  function setSetOnly(on: boolean): void {
    const { set_id } = viewer;
    const { item_id } = viewer.row;
    if (drawing === null || set_id === null || item_id === null) return;
    save(drawing);
    send({ type: 'SetOverlaySetOnly', set_id, item_id, set_only: on });
    if (on) {
      // Each place has its own undo: the item starts from the score's marks, which the core copies.
      const draw = newSession(drawing.draw.committed());
      const target = drawTarget(viewer, true);
      drawing = { draw, target, saved: draw.committed() };
      sent = { target: JSON.stringify(target), overlay: draw.committed() };
    } else {
      sent = null;
      drawing = null;
      resumeOnScore = true;
    }
  }

  $effect(() => {
    if (resumeOnScore && !viewer.overlay_set_only)
      untrack(() => {
        resumeOnScore = false;
        startDrawing();
      });
  });

  /** Runs [change] on the session, draws its result and saves it. */
  function change(change: (draw: DrawSession) => void): void {
    if (drawing === null) return;
    change(drawing.draw);
    drawn++;
    save(drawing);
  }

  function stylus(): void {
    if (stylusSeen) return;
    stylusReported = true;
    send({ type: 'StylusSeen' });
  }

  // Another piece, or the viewer closing, saves the drawings and leaves drawing mode and the notes.
  $effect(() => {
    void piece;
    return () =>
      untrack(() => {
        save(drawing);
        drawing = null;
        notesOpen = false;
        leavingSetOnly = false;
        resumeOnScore = false;
      });
  });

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
    if (lines !== null) {
      linePages?.turn(by);
      return;
    }
    if (look.scroll) {
      turnScroll(by);
      return;
    }
    const next = row + by;
    const target = rows[next];
    if (target === undefined) beyond(by);
    else {
      turnedBy = by;
      page = target[0] ?? 0;
    }
  }

  /** The way the last turn went, for the row it shows to slide in from (slideIn); 0 for none. */
  let turnedBy = 0;

  /** A row of pages shown by a turn slides in from the side it comes from, transform and opacity only (W4). */
  function slideIn(element: HTMLElement): void {
    const by = turnedBy;
    turnedBy = 0;
    const ms = duration(motion.medium);
    if (by === 0 || ms === 0) return;
    element.animate(
      [
        { transform: `translateX(${Math.sign(by) * motion.shift}px)`, opacity: 0 },
        { transform: 'none', opacity: 1 },
      ],
      { duration: ms, easing: 'cubic-bezier(0.22, 0.25, 0, 1)' },
    );
  }

  /** Shows page [index] of the part shown, from its thumbnail: the row it is in, turned to or scrolled to. */
  function jump(index: number): void {
    const to = rows.findIndex((r) => r.includes(index));
    if (to < 0) return;
    if (look.scroll) {
      scroller?.scrollTo({ top: rowElement(to)?.offsetTop ?? 0 });
      return;
    }
    turnedBy = to - row;
    page = rows[to]?.[0] ?? 0;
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

  /**
   * A tap at [x] across the pages' area turns on its outer thirds, or sixths on a phone; none before the pages are in,
   * nor with the setting off.
   */
  function tapAt(x: number, width: number): void {
    if (drawing !== null || !loaded || rows.length === 0 || !layout.edge_taps) return;
    const edge = width / (width < 600 ? 6 : 3);
    if (x < edge) turn(-1);
    else if (x > width - edge) turn(1);
  }

  function tapped(event: MouseEvent): void {
    const box = (event.currentTarget as HTMLElement).getBoundingClientRect();
    tapAt(event.clientX - box.left, box.width);
  }

  /**
   * While the screen changes (a view transition, motion.ts screenChange), the browser gives every tap to the page's
   * root, so one on the pages as the viewer comes in did not turn (#168): it is taken where it lands. Only then (not as
   * it leaves), only a single click (not the second of a double), and only on the pages: its place is the one in the
   * sliding picture of the new screen (W1 #214: it slides in from the right), so within a little shift off their side
   * it counts at their edge, and further out not at all.
   */
  function rootTapped(event: MouseEvent): void {
    const root = document.documentElement;
    if (event.target !== root || !areaBox) return;
    if (root.dataset.screenChange !== 'over' || event.detail > 1) return;
    if (document.querySelector('dialog[open]') !== null) return;
    const box = areaBox.getBoundingClientRect();
    if (event.clientY < box.top || event.clientY > box.bottom) return;
    // Where the sliding picture of the new screen is now: none where the browser draws no view transition.
    const sliding = getComputedStyle(root, '::view-transition-new(root)').transform;
    const shift = sliding === '' || sliding === 'none' ? 0 : new DOMMatrix(sliding).e;
    const x = event.clientX - shift - box.left;
    if (x < -motion.shift || x > box.width + motion.shift) return;
    tapAt(Math.min(Math.max(x, 0), box.width), box.width);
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
    if (by !== undefined) {
      event.preventDefault();
      turn(by);
    } else if (event.key !== ' ' || !(target instanceof Element && target.closest('button'))) {
      scrollByKey(event);
    }
  }

  /**
   * The browser's own scroll keys, for the lines or the scrolled pages. A browser gives them only to what has the focus;
   * moving that there would take a screen reader away from the button just used.
   */
  function scrollByKey(event: KeyboardEvent): void {
    const list = lines !== null ? linePages?.column() : scroller;
    if (!list) return;
    const { scrollTop, clientHeight, scrollHeight } = list;
    const top = {
      ArrowDown: scrollTop + ARROW_STEP,
      ArrowUp: scrollTop - ARROW_STEP,
      ' ': scrollTop + (event.shiftKey ? -SPACE_STEP : SPACE_STEP) * clientHeight,
      Home: 0,
      End: scrollHeight,
    }[event.key];
    if (top === undefined) return;
    event.preventDefault();
    list.scrollTo({ top });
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
    stored = { l, p, s };
    send({ type: 'SetViewerLook', layout: l, pages: p, scale: s });
  }

  const sameScale = (a: ViewerScale, b: ViewerScale) =>
    a.type === b.type && (a.type !== 'Percent' || (b.type === 'Percent' && a.value === b.value));

  /** The percent a fitted page is shown at: the size the page has on screen against its printed size. */
  function fittedPercent(): number {
    const points = sizes[pdfIndex(page)] ?? { w: 595, h: 842 };
    return (sizeOf(page).w / ((points.w / 72) * 96)) * 100;
  }

  /** The bar's Zoom in and Zoom out: the next of the View menu's percentages from the size shown now. */
  function zoom(by: 1 | -1): void {
    const next = zoomTo(by);
    if (next !== undefined) pick(stored.l, stored.p, { type: 'Percent', value: next });
  }
  function zoomTo(by: 1 | -1): number | undefined {
    const now = stored.s.type === 'Percent' ? stored.s.value : fittedPercent();
    return by > 0 ? PERCENTS.find((p) => p > now) : PERCENTS.findLast((p) => p < now);
  }

  /** The line view on or off, from the bar or the View menu; drawing ends with it. */
  function setLines(on: boolean): void {
    menu?.close();
    linesOn = on;
    finishDrawing();
  }

  const wide = $derived(innerWidth >= WIDE_FROM);
  /** The pages of the part shown, by index, for the thumbnails. */
  const pageIndexes = $derived(Array.from({ length: count }, (_, index) => index));
  /**
   * A page of the piece was drawn, or failed to: the thumbnails wait for it. Each piece and version starts afresh.
   */
  let firstDrawn = $derived.by(() => {
    void pieceKey;
    return false;
  });
  /** The thumbnails show on a wide window beside the pages of a score of several, not beside lines. */
  const stripShown = $derived(
    wide && loaded && !failed && lines === null && count > 1 && shownKey === pieceKey && firstDrawn,
  );
  /** The pages on screen, marked in the thumbnails. */
  const onScreen = $derived(rows[row] ?? []);

  /** The thumbnail of page [index], [THUMB_WIDTH] wide. */
  function thumbSize(index: number): { w: number; h: number } {
    const points = sizes[pdfIndex(index)] ?? { w: 595, h: 842 };
    return { w: THUMB_WIDTH, h: Math.round((THUMB_WIDTH * points.h) / points.w) };
  }

  // The thumbnails keep the page being read in view.
  $effect(() => {
    const box = stripBox;
    const first = onScreen[0];
    // Null once the thumbnails are gone.
    if (!box || first === undefined) return;
    const thumb = box.children[first] as HTMLElement | undefined;
    if (thumb === undefined) return;
    const top = thumb.offsetTop - GAP;
    const bottom = thumb.offsetTop + thumb.offsetHeight + GAP;
    if (top < box.scrollTop) box.scrollTop = top;
    else if (bottom > box.scrollTop + box.clientHeight) box.scrollTop = bottom - box.clientHeight;
  });

  /** The name of the version on screen, null when there is only the whole score. */
  const version = $derived(
    versions.length === 0 ? null : shown === null ? t('viewer_version_all') : labels[shown],
  );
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
      version,
      // Lines are not pages, so they are not counted.
      loaded && count > 0 && lines === null ? t('viewer_page_of', page + 1, count) : null,
    ]
      .filter((part) => part !== null)
      .join(' · '),
  );
</script>

<svelte:window
  bind:innerWidth
  bind:innerHeight
  onkeydown={keyDown}
  onkeydowncapture={closePalette}
/>
<svelte:document onclick={rootTapped} />

{#snippet layer(index: number, size: { w: number; h: number }, line = false)}
  <DrawLayer
    page={index}
    w={size.w}
    h={size.h}
    {overlay}
    active={activeStroke}
    drawing={drawing !== null}
    {tool}
    {stylusSeen}
    {line}
    black={line && !whitePaper ? 'currentColor' : '#000'}
    onBegin={(page, x, y, erase) =>
      change((draw) => {
        draw.lines = lines?.lines ?? [];
        draw.begin(page, x, y, erase);
      })}
    onExtend={(x, y) => change((draw) => draw.extend(x, y))}
    onEnd={() => change((draw) => draw.end())}
    onCancel={() => change((draw) => draw.cancel())}
    onStylus={stylus}
    onText={(page, x, y) => {
      textValue = '';
      textAt = { page, x, y };
    }}
    onTextTap={(page, index) => (deleting = { page, index })}
  />
{/snippet}

{#snippet lineLayer(index: number, size: { w: number; h: number })}
  {@const line = lines?.lines[index]}
  {#if layered && line !== undefined}{@render layer(line.mark, size, true)}{/if}
{/snippet}

<!-- data-saving: drawings were sent that no snapshot has yet, which the e2e tests wait for. -->
<main
  class="viewer"
  tabindex="-1"
  bind:this={region}
  aria-label={viewer.row.title}
  data-saving={sent !== null || undefined}
>
  <header class="bar" class:in-set={viewer.set_id !== null}>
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
    {#if wide && loaded && !failed}
      <!-- The look at hand on a wide window (W2); the View menu has all of it. -->
      {#if lines === null}
        <div class="zoom">
          <button
            type="button"
            class="icon"
            aria-label={t('web_viewer_zoom_out')}
            disabled={zoomTo(-1) === undefined}
            onclick={() => zoom(-1)}
          >
            <Icon name="zoom-out" />
          </button>
          <button
            type="button"
            class="fit"
            onclick={() => pick(stored.l, stored.p, { type: 'FitPage' })}
          >
            {look.scale.type === 'Percent'
              ? t('viewer_view_percent', look.scale.value)
              : t('web_viewer_fit')}
          </button>
          <button
            type="button"
            class="icon"
            aria-label={t('web_viewer_zoom_in')}
            disabled={zoomTo(1) === undefined}
            onclick={() => zoom(1)}
          >
            <Icon name="zoom-in" />
          </button>
        </div>
        <button
          type="button"
          class="look"
          aria-pressed={look.twoPages}
          onclick={() => pick(stored.l, look.twoPages ? 'One' : 'Two', stored.s)}
        >
          <Icon name="two-pages" />{t('web_viewer_two_pages')}
        </button>
      {/if}
      {#if hasLines}
        <button
          type="button"
          class="look"
          aria-pressed={linesOn}
          onclick={() => setLines(!linesOn)}
        >
          <Icon name="lines" />{t('viewer_view_lines')}
        </button>
      {/if}
      <span class="divider"></span>
    {/if}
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
    {#if drawing === null && hasMarks}
      <button
        type="button"
        class="icon"
        aria-label={t(showDrawings ? 'drawings_hide' : 'drawings_show')}
        aria-pressed={!showDrawings}
        onclick={() => (showDrawings = !showDrawings)}
      >
        <Icon name="eye-off" />
      </button>
    {/if}
    <button
      type="button"
      class="icon"
      aria-label={t('viewer_draw')}
      aria-pressed={drawing !== null}
      onclick={() => (drawing === null ? startDrawing() : finishDrawing())}
    >
      <Icon name="draw" />
    </button>
    <button
      type="button"
      class="icon"
      aria-label={t('viewer_notes')}
      aria-haspopup="dialog"
      onclick={() => (notesOpen = true)}
    >
      <Icon name="note" />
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

  {#if drawing !== null}
    <div class="tools" role="toolbar" aria-label={t('viewer_draw')}>
      {#each TOOLS as [name, label, icon] (name)}
        <button
          type="button"
          class="icon"
          aria-label={t(label)}
          aria-pressed={tool === name}
          onpointerdown={() => (paletteWasOpen = palette?.matches(':popover-open') ?? false)}
          onclick={(event) => {
            const pen = name === 'pen' || name === 'highlighter';
            if (tool !== name) change((draw) => (draw.tool = name));
            else if (pen && !colorsInBar.current && !paletteWasOpen)
              openPalette(event.currentTarget, false);
          }}
        >
          <Icon name={icon} />
          {#if name === 'pen' || name === 'highlighter'}
            <span
              class="ink"
              style:background="#{rgbOf(colors[name]).toString(16).padStart(6, '0')}"
            ></span>
          {/if}
        </button>
      {/each}
      {#if colorsInBar.current && (tool === 'pen' || tool === 'highlighter')}
        <DrawColors
          highlighter={tool === 'highlighter'}
          color={colors[tool]}
          onChoose={chooseColor}
          onMore={(event) => openPalette(event.currentTarget as HTMLElement, true)}
        />
      {/if}
      <div class="palette" popover="auto" bind:this={palette}>
        {#if tool === 'pen' || tool === 'highlighter'}
          <DrawColors
            highlighter={tool === 'highlighter'}
            color={colors[tool]}
            more={paletteMore}
            onChoose={chooseColor}
            onMore={() => (paletteMore = true)}
          />
        {/if}
      </div>
      <span class="gap"></span>
      <button
        type="button"
        class="icon"
        aria-label={t('draw_undo')}
        disabled={!(drawn >= 0 && drawing.draw.canUndo)}
        onclick={() => change((draw) => draw.undo())}
      >
        <Icon name="undo" />
      </button>
      <button
        type="button"
        class="icon"
        aria-label={t('draw_redo')}
        disabled={!(drawn >= 0 && drawing.draw.canRedo)}
        onclick={() => change((draw) => draw.redo())}
      >
        <Icon name="redo" />
      </button>
      <button
        type="button"
        class="icon"
        aria-label={t('draw_clear_page')}
        onclick={() => (clearing = true)}
      >
        <Icon name="delete" />
      </button>
      {#if onPiece}
        <label class="switch">
          {t('web_draw_set_only')}
          <input
            type="checkbox"
            role="switch"
            checked={'set_id' in drawing.target}
            onchange={(event) => {
              if (event.currentTarget.checked) {
                setSetOnly(true);
              } else {
                // Stays on until the confirmation.
                event.currentTarget.checked = true;
                leavingSetOnly = true;
              }
            }}
          />
        </label>
      {/if}
      {#if colorsInBar.current}
        <button type="button" class="primary" onclick={finishDrawing}>{t('draw_done')}</button>
      {:else}
        <button type="button" class="icon done" aria-label={t('draw_done')} onclick={finishDrawing}>
          <Icon name="check" />
        </button>
      {/if}
    </div>
  {/if}
  {#if bars !== null && drawing === null}
    <div class="tools line-tools" role="toolbar" aria-label={t('viewer_view_lines')}>
      <button
        type="button"
        class="look"
        aria-pressed={picking}
        onclick={() => (picking = !picking)}
      >
        <Icon name="note" />{t('web_bar_note')}
      </button>
      <button
        type="button"
        class="look"
        aria-expanded={barListOpen}
        bind:this={barListButton}
        onclick={() => (barListOpen ? closeBarList() : (barListOpen = true))}
      >
        {t('web_bar_notes_count', viewer.bar_notes.length)}
      </button>
    </div>
  {/if}
  {#if viewer.content_changed}
    <p class="changed" role="alert">{t('viewer_content_changed')}</p>
  {/if}

  <div class="body">
    {#if stripShown && opened !== null}
      {@const doc = opened.doc}
      <!-- The pages as thumbnails, those on screen marked; one shows its page (W2). -->
      <nav class="strip" aria-label={t('web_viewer_pages')} bind:this={stripBox}>
        {#each pageIndexes as index (index)}
          {@const size = thumbSize(index)}
          <button
            type="button"
            aria-label={t('web_viewer_go_to_page', index + 1)}
            aria-current={onScreen.includes(index) ? 'page' : undefined}
            onclick={() => jump(index)}
          >
            <PageCanvas
              {doc}
              number={pdfIndex(index) + 1}
              w={size.w}
              h={size.h}
              lazy
              root={stripBox}
              slot={thumbSlot}
            />
            <span aria-hidden="true">{index + 1}</span>
          </button>
        {/each}
      </nav>
    {/if}
    <!-- Taps on the outer thirds turn the pages; the keyboard turns and scrolls them (keyDown). -->
    <!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions -->
    <div
      class="area"
      bind:this={areaBox}
      bind:clientWidth={areaWidth}
      bind:clientHeight={areaHeight}
      onclick={tapped}
    >
      {#if failed}
        <p class="error" role="alert">{t('web_viewer_cannot_open')}</p>
      {:else if !loaded && viewer.row.thumbnail !== null}
        <!-- While the PDF opens, its kept first-page picture (#166). -->
        <div class="first"><Thumb name={viewer.row.thumbnail} /></div>
      {:else if loaded && opened !== null && shownKey === pieceKey && areaWidth > 0}
        {@const doc = opened.doc}
        {#if lines !== null}
          <LinePages
            bind:this={linePages}
            lines={lines.lines}
            layer={lineLayer}
            start={startLine(lines.lines.length)}
            width={lineWidth}
            blank={linesDrawn === null ? 0 : lineBlank(linesDrawn.file, innerWidth, notationZoom)}
            white={whitePaper}
            onLine={(line) => (read = { key: lineKey, line, count: lines?.lines.length ?? 1 })}
            onBeyond={beyond}
            marks={bars === null || drawing !== null ? [] : marks}
            onMark={(bar) => (opening = noteOn(bar) ?? null)}
            {picking}
            onPick={bars === null || drawing !== null ? undefined : pickBar}
          />
        {:else if look.scroll}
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
                      onDrawn={() => (firstDrawn = true)}
                      onFailed={() => (firstDrawn = true)}
                    >
                      {#if layered}{@render layer(pdfIndex(index), size)}{/if}
                    </PageCanvas>
                  {/each}
                </div>
              {/each}
            </div>
          {/key}
        {:else}
          <div class="turned">
            {#key row}
              <div class="row" {@attach slideIn}>
                {#each rows[row] ?? [] as index (index)}
                  {@const size = sizeOf(index)}
                  <PageCanvas
                    {doc}
                    number={pdfIndex(index) + 1}
                    w={size.w}
                    h={size.h}
                    label={t('viewer_page_description', index + 1, count)}
                    onDrawn={() => (firstDrawn = true)}
                    onFailed={() => (firstDrawn = true)}
                  >
                    {#if layered}{@render layer(pdfIndex(index), size)}{/if}
                  </PageCanvas>
                {/each}
              </div>
            {/key}
          </div>
        {/if}
      {/if}
      <p class="cue" role="status">
        {#key cue}{#if cue !== null}<span>{cue.text}</span>{/if}{/key}
      </p>
    </div>
    {#if barListOpen && wide}
      <!-- svelte-ignore a11y_no_noninteractive_element_interactions -->
      <aside
        class="bar-notes"
        aria-labelledby="bar-notes-title"
        onkeydown={(event) => {
          if (event.key !== 'Escape') return;
          event.preventDefault();
          closeBarList();
        }}
      >
        <header class="bar">
          <h2 id="bar-notes-title">{t('web_bar_notes')}</h2>
          <button
            type="button"
            class="icon"
            aria-label={t('viewer_close_notes')}
            {@attach (button) => button.focus()}
            onclick={closeBarList}
          >
            <Icon name="close" />
          </button>
        </header>
        {@render barList(false)}
      </aside>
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
  {#if versions.length > 0}
    <section aria-labelledby="view-version">
      <h2 id="view-version">{t('viewer_view_version')}</h2>
      <div class="pills">
        {#each labels as name, index (index)}
          <button
            type="button"
            class="pill"
            aria-pressed={shown === index}
            onclick={() => {
              menu?.close();
              send({ type: 'SetViewerVersion', choice: { type: 'Named', name } });
            }}
          >
            {name}
          </button>
        {/each}
        <button
          type="button"
          class="pill"
          aria-pressed={shown === null}
          onclick={() => {
            menu?.close();
            send({ type: 'SetViewerVersion', choice: { type: 'All' } });
          }}
        >
          {t('viewer_version_all')}
        </button>
      </div>
    </section>
  {/if}
  {#if hasLines}
    <label class="switch">
      {t('viewer_view_lines')}
      <input
        type="checkbox"
        role="switch"
        checked={linesOn}
        onchange={(event) => setLines(event.currentTarget.checked)}
      />
    </label>
    {#if linesOn && darkTheme}
      <label class="switch">
        {t('viewer_view_white_paper')}
        <input
          type="checkbox"
          role="switch"
          checked={layout.white_paper}
          onchange={(event) => {
            menu?.close();
            send({ type: 'SetWhitePaper', on: event.currentTarget.checked });
          }}
        />
      </label>
    {/if}
    {#if lines !== null && shownScale !== null}
      {@const percent = Math.round(notationZoom * 100)}
      {@const smaller = notationStep(percent, false)}
      {@const larger = largerSize(percent, shownScale)}
      <div class="stepper">
        <span id="notation-size">{t('viewer_view_notation_size')}</span>
        <button
          type="button"
          aria-label={t('viewer_view_notation_smaller')}
          disabled={smaller === null}
          onclick={() => smaller !== null && send({ type: 'SetNotationSize', percent: smaller })}
        >
          −
        </button>
        <output aria-labelledby="notation-size">
          {t('viewer_view_percent', Math.round(Math.min(shownScale, notationZoom) * 100))}
        </output>
        <button
          type="button"
          aria-label={t('viewer_view_notation_larger')}
          disabled={larger === null}
          onclick={() => larger !== null && send({ type: 'SetNotationSize', percent: larger })}
        >
          +
        </button>
      </div>
    {/if}
  {/if}
  {#if !linesOn || !hasLines}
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
  {/if}
</dialog>

<Modal open={notesOpen} title={t('viewer_notes')} onClose={() => (notesOpen = false)}>
  <div class="notes">
    <NoteBlocks row={viewer.row} setName={viewer.set_name} {send} />
  </div>
  <div class="actions">
    <button type="button" class="text" onclick={() => (notesOpen = false)}>
      {t('viewer_close_notes')}
    </button>
  </div>
</Modal>

{#snippet barList(inSheet: boolean)}
  {#if viewer.bar_notes.length === 0}
    <p class="muted bar-notes-empty" class:in-sheet={inSheet}>{t('web_bar_notes_empty')}</p>
  {:else}
    <ul class="bar-note-list" class:in-sheet={inSheet}>
      {#each viewer.bar_notes as note (note.bar)}
        <li>
          <button
            type="button"
            onclick={() => {
              if (inSheet) barListOpen = false;
              showBar(note.bar);
            }}
          >
            <span class="bar-number">{t('web_bar_note_bar', note.bar)}</span>
            <span class="bar-text">{note.text}</span>
          </button>
        </li>
      {/each}
    </ul>
  {/if}
{/snippet}

<Modal open={barListOpen && !wide} title={t('web_bar_notes')} onClose={closeBarList} sheet>
  {@render barList(true)}
  <div class="actions">
    <button type="button" class="text" onclick={closeBarList}>{t('viewer_close_notes')}</button>
  </div>
</Modal>

<Modal
  open={opening !== null}
  title={opening === null ? '' : t('web_bar_note_bar', opening.bar)}
  onClose={() => (opening = null)}
>
  {#if opening !== null}
    <p class="bar-note-text">{opening.text}</p>
    <p class="muted bar-note-date">{noteDate(opening.modified)}</p>
    <div class="actions">
      <button
        type="button"
        class="text"
        onclick={() => {
          const bar = opening?.bar ?? null;
          opening = null;
          if (bar !== null) send({ type: 'DeleteBarNote', note_key: viewer.row.note_key, bar });
        }}
      >
        {t('draw_delete')}
      </button>
      <button
        type="button"
        class="primary"
        onclick={() => {
          writing = opening?.bar ?? null;
          opening = null;
        }}
      >
        {t('note_edit')}
      </button>
    </div>
  {/if}
</Modal>

{#if writing !== null}
  {@const bar = writing}
  <NoteEditor
    title={t('web_bar_note_on', bar)}
    text={noteOn(bar)?.text ?? ''}
    sheet
    onSave={(text) => {
      send({ type: 'SaveBarNote', note_key: viewer.row.note_key, bar, text });
      writing = null;
    }}
    onClose={() => (writing = null)}
  />
{/if}

<Modal
  open={clearing}
  title={t(lines === null ? 'draw_clear_question' : 'draw_clear_lines_question')}
  onClose={() => (clearing = false)}
>
  <div class="actions">
    <button type="button" class="text" onclick={() => (clearing = false)}>{t('set_cancel')}</button>
    <button
      type="button"
      class="primary danger"
      onclick={() => {
        clearing = false;
        const strip = lines;
        change((draw) =>
          strip === null ? draw.clearPage(pdfIndex(page)) : draw.clearLines(strip.lines),
        );
      }}
    >
      {t('draw_clear')}
    </button>
  </div>
</Modal>

<Modal
  open={leavingSetOnly}
  title={t('web_draw_set_only_off_question')}
  onClose={() => (leavingSetOnly = false)}
>
  <p class="message">{t('web_draw_set_only_off_text')}</p>
  <div class="actions">
    <button type="button" class="text" onclick={() => (leavingSetOnly = false)}>
      {t('set_cancel')}
    </button>
    <button
      type="button"
      class="primary"
      onclick={() => {
        leavingSetOnly = false;
        setSetOnly(false);
      }}
    >
      {t('web_draw_set_only_off_confirm')}
    </button>
  </div>
</Modal>

<Modal open={textAt !== null} title={t('draw_add_text')} onClose={() => (textAt = null)}>
  <form
    class="text-form"
    onsubmit={(event) => {
      event.preventDefault();
      const at = textAt;
      textAt = null;
      if (at !== null)
        change((draw) => {
          draw.lines = lines?.lines ?? [];
          draw.addText(at.page, at.x, at.y, textValue);
        });
    }}
  >
    <!-- svelte-ignore a11y_autofocus -->
    <input class="field" bind:value={textValue} aria-label={t('draw_text')} autofocus />
    <div class="actions">
      <button type="button" class="text" onclick={() => (textAt = null)}>{t('set_cancel')}</button>
      <button type="submit" class="primary" disabled={textValue.trim() === ''}>
        {t('draw_add')}
      </button>
    </div>
  </form>
</Modal>

<Modal
  open={deleting !== null}
  title={t('draw_delete_text_question')}
  onClose={() => (deleting = null)}
>
  <div class="actions">
    <button type="button" class="text" onclick={() => (deleting = null)}>{t('set_cancel')}</button>
    <button
      type="button"
      class="primary danger"
      onclick={() => {
        const at = deleting;
        deleting = null;
        if (at !== null) change((draw) => draw.deleteText(at.page, at.index));
      }}
    >
      {t('draw_delete')}
    </button>
  </div>
</Modal>

<style>
  .tools {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: var(--space-xs);
    padding: 0 var(--space-s) var(--space-xs);
  }
  .tools .gap {
    flex: 1;
  }
  .tools button[aria-pressed='true'] {
    background: var(--accent-soft);
    color: var(--accent);
  }
  .tools .icon {
    position: relative;
  }
  .tools .done {
    background: var(--accent);
    color: var(--on-accent);
  }
  /* A phone: the eight buttons in one row, a little narrower where 48 px do not fit, and In this set only under them. */
  @media (max-width: 759px) {
    .tools {
      gap: 0;
      padding-inline: 3px;
    }
    .tools > .icon {
      width: min(48px, calc((100vw - 6px) / 8));
    }
    .tools .switch {
      order: 1;
      width: 100%;
    }
  }
  /* The pen's colour, under its icon. */
  .ink {
    position: absolute;
    inset: auto 15px 5px;
    height: 4px;
    border-radius: 2px;
    box-shadow: 0 0 0 1px var(--line);
    forced-color-adjust: none;
  }
  .palette {
    margin: 0;
    inset: auto;
    padding: 4px 8px;
    border: 1px solid var(--line);
    border-radius: 28px;
    background: var(--surface);
    box-shadow: 0 10px 30px rgb(0 0 0 / 0.16);
  }
  .palette:popover-open {
    transform-origin: top left;
    animation: menu-in var(--motion-quick) var(--ease-emphasized);
  }
  .tools .primary {
    align-self: auto;
  }
  .line-tools {
    padding-block-start: var(--space-xs);
  }
  /* A set's Previous and Next leave a phone's bar no room for the title: Back and the title, then the buttons (#240). */
  @media (max-width: 599px) {
    .bar.in-set {
      flex-wrap: wrap;
      justify-content: space-between;
      row-gap: 0;
    }
    .bar.in-set .heading {
      flex: 1 1 calc(100% - 48px - var(--space-s));
    }
  }
  .bar-notes {
    display: flex;
    flex-direction: column;
    width: var(--wide-details);
    flex: none;
    overflow-y: auto;
    border-inline-start: 1px solid var(--line);
    background: var(--surface);
    animation: pane-in var(--motion-medium) var(--ease-emphasized) both;
  }
  @keyframes pane-in {
    from {
      transform: translateX(100%);
    }
  }
  @media (prefers-reduced-motion: reduce) {
    .bar-notes {
      animation: none;
    }
  }
  .bar-notes .bar {
    padding: 0 var(--space-s) 0 var(--space-m);
  }
  .bar-notes h2 {
    flex: 1;
    margin: 0;
    font-size: var(--text-m);
  }
  .bar-notes-empty {
    margin: 0;
    padding: 0 var(--space-m);
  }
  .bar-notes-empty.in-sheet {
    padding: 0;
  }
  .bar-note-list {
    margin: 0;
    padding: 0 var(--space-s) var(--space-m);
    list-style: none;
  }
  .bar-note-list.in-sheet {
    padding: 0;
  }
  .bar-note-list button {
    display: grid;
    gap: 2px;
    width: 100%;
    min-height: 48px;
    padding: var(--space-s) var(--space-m);
    border: none;
    border-radius: var(--radius);
    background: none;
    color: var(--text);
    font: inherit;
    text-align: start;
    cursor: pointer;
  }
  .bar-note-list button:hover {
    background: var(--field);
  }
  .bar-number {
    color: var(--accent);
    font-size: var(--text-s);
    font-weight: 600;
  }
  .bar-text,
  .bar-note-text {
    overflow-wrap: anywhere;
    white-space: pre-wrap;
  }
  .bar-note-text,
  .bar-note-date {
    margin: 0;
  }
  .bar-note-date {
    font-size: var(--text-s);
  }
  .changed {
    margin: 0;
    padding: var(--space-xs) var(--space-m);
    color: var(--error);
  }
  .notes {
    display: grid;
    gap: var(--space-m);
  }
  .text-form {
    display: grid;
    gap: var(--space-m);
  }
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
  .body {
    display: flex;
    flex: 1;
    min-height: 0;
  }
  .area {
    position: relative;
    flex: 1;
    min-width: 0;
    background: var(--field);
  }
  .strip {
    position: relative;
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: var(--space-s);
    width: 120px;
    flex: none;
    box-sizing: border-box;
    padding: var(--space-m) 0;
    overflow-y: auto;
    border-inline-end: 1px solid var(--line);
  }
  .strip button {
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: var(--space-xs);
    padding: var(--space-xs);
    border: none;
    border-radius: 8px;
    background: none;
    color: var(--text-muted);
    font: inherit;
    font-size: var(--text-s);
    cursor: pointer;
  }
  .strip button[aria-current='page'] {
    outline: 2px solid var(--accent);
    color: var(--accent);
  }
  .zoom {
    display: flex;
    align-items: center;
    border-radius: 10px;
    background: var(--field);
  }
  .zoom .fit {
    min-width: 52px;
    min-height: 40px;
    border: none;
    background: none;
    color: var(--text);
    font: inherit;
    cursor: pointer;
  }
  .look {
    display: flex;
    align-items: center;
    gap: var(--space-xs);
    min-height: 40px;
    padding: 0 var(--space-m);
    border: 1px solid var(--line);
    border-radius: 20px;
    background: none;
    color: var(--text);
    font: inherit;
    white-space: nowrap;
    cursor: pointer;
  }
  .look :global(svg) {
    width: 18px;
    height: 18px;
  }
  .look[aria-pressed='true'] {
    border-color: var(--accent-soft);
    background: var(--accent-soft);
    color: var(--accent);
  }
  .divider {
    width: 1px;
    height: 24px;
    margin: 0 var(--space-xs);
    background: var(--line);
  }
  .first {
    position: absolute;
    inset: var(--space-m);
  }
  .first :global(img) {
    object-fit: contain;
    object-position: center;
  }
  .area > .error {
    padding: var(--space-l);
  }
  .cue {
    position: absolute;
    inset: auto 0 var(--space-l);
    box-sizing: border-box;
    width: fit-content;
    max-width: calc(100% - 2 * var(--space-m));
    margin: 0 auto;
    padding: var(--space-s) var(--space-m);
    border-radius: 20px;
    /* A raised card in the app's colours, so it reads on a white page in light and dark. */
    background: var(--surface);
    color: var(--text);
    box-shadow: var(--page-shadow);
    pointer-events: none;
  }
  .cue:empty {
    padding: 0;
    box-shadow: none;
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
  /* It grows from its button, above its end, fading in (W1, #214); with less motion it only fades. */
  dialog.menu[open] {
    transform-origin: top right;
    animation: menu-in var(--motion-quick) var(--ease-emphasized);
  }
  @keyframes menu-in {
    from {
      opacity: 0;
      transform: scale(0.95);
    }
  }
  @media (prefers-reduced-motion: reduce) {
    @keyframes menu-in {
      from {
        opacity: 0;
      }
    }
  }
  .menu h2 {
    margin: var(--space-s) var(--space-m) var(--space-xs);
    color: var(--text-muted);
    font-size: var(--text-s);
  }
  .switch {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: var(--space-m);
    min-height: 48px;
    padding: 0 var(--space-m);
    cursor: pointer;
  }
  /* Notation size: − value +, as One UI's text-size stepper. */
  .stepper {
    display: flex;
    align-items: center;
    gap: var(--space-xs);
    min-height: 48px;
    padding: 0 var(--space-xs) 0 var(--space-m);
  }
  .stepper span {
    flex: 1;
  }
  .stepper output {
    min-width: 4ch;
    text-align: center;
    font-variant-numeric: tabular-nums;
  }
  .stepper button {
    width: 48px;
    height: 48px;
    border: none;
    border-radius: 50%;
    background: none;
    color: var(--accent);
    font: inherit;
    font-size: 1.5rem;
    line-height: 1;
    cursor: pointer;
  }
  .stepper button:hover:not(:disabled) {
    background: var(--field);
  }
  .stepper button:disabled {
    color: var(--text-muted);
    opacity: 0.4;
    cursor: default;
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
