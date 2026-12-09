<script lang="ts">
  // A download's progress: a bar that fills, with "12 MB of 80 MB" under it; a moving bar and only
  // the bytes so far when the server did not say how big the file is.
  import { language, t } from '../lib/i18n';

  let { read, total }: { read: number; total: number } = $props();

  /** [bytes] as a short size, in units of 1000 as Android's Formatter.formatShortFileSize. */
  function size(bytes: number): string {
    const units = ['byte', 'kilobyte', 'megabyte', 'gigabyte'] as const;
    let value = bytes;
    let unit = 0;
    while (value >= 1000 && unit < units.length - 1) {
      value /= 1000;
      unit++;
    }
    return new Intl.NumberFormat(language(), {
      style: 'unit',
      unit: units[unit],
      unitDisplay: 'short',
      maximumFractionDigits: value < 10 && unit > 0 ? 1 : 0,
    }).format(value);
  }
</script>

<div class="progress">
  {#if total > 0}
    <progress value={Math.min(read, total)} max={total}></progress>
    <span>{t('link_progress', size(read), size(total))}</span>
  {:else}
    <progress></progress>
    <span>{size(read)}</span>
  {/if}
</div>

<style>
  .progress {
    display: grid;
    gap: var(--space-s);
  }
  progress {
    width: 100%;
    accent-color: var(--accent);
  }
  span {
    color: var(--text-muted);
    font-size: 0.875rem;
  }
</style>
