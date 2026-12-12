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
      | 'check';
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
  {#if name === 'search'}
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
  {:else if name === 'list'}
    <path d="M4 6h16M4 12h16M4 18h16" />
  {:else}
    <path d="M5 4v16M10 4v16M15 4.5l4.5 15" />
  {/if}
</svg>
