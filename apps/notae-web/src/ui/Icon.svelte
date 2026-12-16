<script lang="ts">
  // The app's few glyphs, drawn inline in the text colour. Decorative: the button around one names it.
  let {
    name,
  }: {
    name:
      | 'search'
      | 'back'
      | 'close'
      | 'grid'
      | 'list'
      | 'library'
      | 'view'
      | 'previous'
      | 'next'
      | 'check'
      | 'recent'
      | 'star'
      | 'star-filled'
      | 'sets'
      | 'settings'
      | 'add'
      | 'note'
      | 'edit'
      | 'delete'
      | 'share'
      | 'reorder'
      | 'up'
      | 'down'
      | 'draw'
      | 'highlighter'
      | 'eraser'
      | 'text'
      | 'undo'
      | 'redo'
      | 'person'
      | 'more'
      | 'panel-left-close'
      | 'panel-left-open'
      | 'drag'
      | 'play'
      | 'info'
      | 'folder'
      | 'link'
      | 'archive'
      | 'sync'
      | 'zoom-in'
      | 'zoom-out'
      | 'two-pages'
      | 'lines'
      | 'eye-off';
  } = $props();
</script>

<svg
  viewBox="0 0 24 24"
  width="24"
  height="24"
  aria-hidden="true"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  {#if name === 'panel-left-close' || name === 'panel-left-open'}
    <rect x="3" y="3" width="18" height="18" rx="2" />
    <path d="M9 3v18" />
    <path d={name === 'panel-left-close' ? 'm16 15-3-3 3-3' : 'm14 9 3 3-3 3'} />
  {:else if name === 'drag'}
    <!-- Android's ic_grip_vertical: two columns of three dots. -->
    {#each [8, 14] as x (x)}
      {#each [5, 12, 19] as y (y)}
        <circle cx={x + 1} cy={y} r="1" />
      {/each}
    {/each}
  {:else if name === 'zoom-in' || name === 'zoom-out'}
    <circle cx="10.5" cy="10.5" r="6.5" />
    <path d="m15.5 15.5 5 5M7.5 10.5h6" />
    {#if name === 'zoom-in'}<path d="M10.5 7.5v6" />{/if}
  {:else if name === 'two-pages'}
    <rect x="2.5" y="4" width="8.5" height="16" rx="1" />
    <rect x="13" y="4" width="8.5" height="16" rx="1" />
  {:else if name === 'lines'}
    <path d="M4 6h16M4 10h16M4 14h16M4 18h10" />
  {:else if name === 'search'}
    <circle cx="10.5" cy="10.5" r="6.5" />
    <path d="m15.5 15.5 5 5" />
  {:else if name === 'back'}
    <path d="M20 12H4m6-7-7 7 7 7" />
  {:else if name === 'close'}
    <path d="M6 6l12 12M18 6 6 18" />
  {:else if name === 'grid'}
    <rect x="4" y="4" width="6.5" height="6.5" rx="1.5" />
    <rect x="13.5" y="4" width="6.5" height="6.5" rx="1.5" />
    <rect x="4" y="13.5" width="6.5" height="6.5" rx="1.5" />
    <rect x="13.5" y="13.5" width="6.5" height="6.5" rx="1.5" />
  {:else if name === 'view'}
    <path
      d="M12 6.5C10 5 7 4.5 3.5 5v13c3.5-.5 6.5 0 8.5 1.5 2-1.5 5-2 8.5-1.5V5C17 4.5 14 5 12 6.5Zm0 0v13"
    />
  {:else if name === 'previous'}
    <path d="m15 5-7 7 7 7" />
  {:else if name === 'next'}
    <path d="m9 5 7 7-7 7" />
  {:else if name === 'check'}
    <path d="m5 12.5 4.5 4.5L19 7.5" />
  {:else if name === 'recent'}
    <circle cx="12" cy="12" r="8.5" />
    <path d="M12 7.5V12l3 2" />
  {:else if name === 'star' || name === 'star-filled'}
    <path
      d="m12 3.5 2.6 5.3 5.9.9-4.3 4.1 1 5.8-5.2-2.7-5.2 2.7 1-5.8-4.3-4.1 5.9-.9Z"
      fill={name === 'star-filled' ? 'currentColor' : 'none'}
    />
  {:else if name === 'sets'}
    <path d="M3.5 7a2 2 0 0 1 2-2h4l2 2.5h7a2 2 0 0 1 2 2V17a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2Z" />
  {:else if name === 'settings'}
    <circle cx="12" cy="12" r="3" />
    <path
      d="M12 3v2.5M12 18.5V21M3 12h2.5M18.5 12H21M5.6 5.6l1.8 1.8M16.6 16.6l1.8 1.8M5.6 18.4l1.8-1.8M16.6 7.4l1.8-1.8"
    />
  {:else if name === 'add'}
    <path d="M12 5v14M5 12h14" />
  {:else if name === 'note'}
    <path d="M5 4h14v11l-5 5H5Z" />
    <path d="M14 20v-5h5M8.5 9h7M8.5 12.5h4" />
  {:else if name === 'edit' || name === 'draw'}
    <path d="M4 20h4L19 9l-4-4L4 16Z" />
    <path d="m13.5 6.5 4 4" />
  {:else if name === 'delete'}
    <path d="M4.5 7h15M9.5 7V4.5h5V7M6.5 7l1 13h9l1-13" />
  {:else if name === 'share'}
    <path d="M12 15V4m-4.5 4L12 3.5 16.5 8" />
    <path d="M5 12v7.5h14V12" />
  {:else if name === 'reorder'}
    <path d="M7 4v16m-3.5-3.5L7 20l3.5-3.5M17 20V4m-3.5 3.5L17 4l3.5 3.5" />
  {:else if name === 'up'}
    <path d="m5 15 7-7 7 7" />
  {:else if name === 'down'}
    <path d="m5 9 7 7 7-7" />
  {:else if name === 'eye-off'}
    <path d="M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12Z" />
    <circle cx="12" cy="12" r="3" />
    <path d="m4 4 16 16" />
  {:else if name === 'highlighter'}
    <path d="m9 15-3 3 1.5 1.5H11l1-1M9 15l8.5-8.5 3 3L12 18" />
  {:else if name === 'eraser'}
    <path d="M8.5 19.5h11M4.5 15.5 14 6l5 5-8.5 8.5h-2Z" />
  {:else if name === 'text'}
    <path d="M5 6V4.5h14V6M12 4.5v15m-3 0h6" />
  {:else if name === 'undo'}
    <path d="M9 14 4 9l5-5" />
    <path d="M4 9h10.5a5.5 5.5 0 0 1 0 11H11" />
  {:else if name === 'redo'}
    <path d="m15 14 5-5-5-5" />
    <path d="M20 9H9.5a5.5 5.5 0 0 0 0 11H13" />
  {:else if name === 'person'}
    <circle cx="12" cy="8" r="3.5" />
    <path d="M5 20c.8-3.6 3.6-5.5 7-5.5s6.2 1.9 7 5.5" />
  {:else if name === 'more'}
    <circle cx="12" cy="5.5" r="1" fill="currentColor" />
    <circle cx="12" cy="12" r="1" fill="currentColor" />
    <circle cx="12" cy="18.5" r="1" fill="currentColor" />
  {:else if name === 'play'}
    <path d="M8 5.5v13l10.5-6.5Z" fill="currentColor" />
  {:else if name === 'info'}
    <circle cx="12" cy="12" r="8.5" />
    <path d="M12 11v5.5M12 7.5v.5" />
  {:else if name === 'folder'}
    <path
      d="M3.5 7.5v10a1.5 1.5 0 0 0 1.5 1.5h14a1.5 1.5 0 0 0 1.5-1.5V9A1.5 1.5 0 0 0 19 7.5h-7L10 5H5a1.5 1.5 0 0 0-1.5 1.5Z"
    />
  {:else if name === 'link'}
    <path d="M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1" />
    <path d="M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1" />
  {:else if name === 'archive'}
    <rect x="3.5" y="4.5" width="17" height="4" rx="1" />
    <path d="M5 8.5v10a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-10M10 12.5h4" />
  {:else if name === 'sync'}
    <path d="M19.5 12a7.5 7.5 0 0 1-13 5.1M4.5 12a7.5 7.5 0 0 1 13-5.1" />
    <path d="M17.5 3v4h-4M6.5 21v-4h4" />
  {:else if name === 'list'}
    <path d="M4 6h16M4 12h16M4 18h16" />
  {:else}
    <path d="M5 4v16M10 4v16M15 4.5l4.5 15" />
  {/if}
</svg>
