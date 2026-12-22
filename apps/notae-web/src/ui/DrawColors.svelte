<script lang="ts">
  // The colours of the drawing pens, as DrawToolBar.kt: the chosen pen's six by name, then "More colors" (marked when
  // the colour is none of the six), which opens thirty; with [more], the thirty.
  import { DRAW_COLORS, HIGHLIGHTER_COLORS, PEN_COLORS, colorName, rgbOf } from '../lib/drawing';
  import { t } from '../lib/i18n';
  import Icon from './Icon.svelte';

  let {
    highlighter,
    color,
    more = false,
    onChoose,
    onMore,
  }: {
    highlighter: boolean;
    /** The pen's colour now, ARGB. */
    color: number;
    more?: boolean;
    onChoose: (rgb: number) => void;
    onMore?: (event: MouseEvent) => void;
  } = $props();

  const named = $derived(highlighter ? HIGHLIGHTER_COLORS : PEN_COLORS);
  const colors = $derived(more ? DRAW_COLORS : named.map(([rgb]) => rgb));
  const current = $derived(rgbOf(color));
</script>

<div class="colors" class:more role="group" aria-label={t('draw_more_colors')}>
  {#each colors as rgb (rgb)}
    {@const [key, number] = colorName(rgb)}
    <button
      type="button"
      aria-label={t(key, number)}
      aria-pressed={rgb === current}
      onclick={() => onChoose(rgb)}
    >
      <span style:background="#{rgb.toString(16).padStart(6, '0')}"></span>
    </button>
  {/each}
  {#if !more}
    <button
      type="button"
      class="icon"
      class:chosen={!colors.includes(current)}
      aria-label={t('draw_more_colors')}
      onclick={onMore}
    >
      <Icon name="add" />
    </button>
  {/if}
</div>

<style>
  .colors {
    display: flex;
  }
  .more {
    display: grid;
    grid-template-columns: repeat(6, 48px);
  }
  button:not(.icon) {
    display: grid;
    place-items: center;
    width: 48px;
    height: 48px;
    padding: 0;
    border: 0;
    border-radius: 50%;
    background: none;
    cursor: pointer;
  }
  span {
    width: 28px;
    height: 28px;
    border-radius: 50%;
    box-shadow: 0 0 0 1px var(--line);
    forced-color-adjust: none;
  }
  [aria-pressed='true'] span {
    outline: 3px solid var(--accent);
    outline-offset: 3px;
  }
  .chosen {
    background: var(--accent-soft);
    color: var(--accent);
  }
  @media (max-width: 359px) {
    .colors:not(.more) {
      flex-wrap: wrap;
    }
  }
</style>
