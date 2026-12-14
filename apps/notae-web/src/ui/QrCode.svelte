<script lang="ts">
  // A QR code on a canvas: dark on white in either theme, with the quiet zone of four modules a
  // scanner needs.
  import type { QrMatrix } from '../lib/core/types';

  let { matrix, label }: { matrix: QrMatrix; label: string } = $props();

  const QUIET = 4;
  /** Canvas pixels a module is wide; the page scales the canvas down to fit. */
  const UNIT = 8;

  const side = $derived((matrix.size + 2 * QUIET) * UNIT);
  let canvas = $state<HTMLCanvasElement>();

  $effect(() => {
    const context = canvas?.getContext('2d');
    if (!context) return;
    context.fillStyle = '#ffffff';
    context.fillRect(0, 0, side, side);
    context.fillStyle = '#000000';
    matrix.dark.forEach((dark, at) => {
      if (!dark) return;
      const row = Math.floor(at / matrix.size);
      const column = at % matrix.size;
      context.fillRect((column + QUIET) * UNIT, (row + QUIET) * UNIT, UNIT, UNIT);
    });
  });
</script>

<div role="img" aria-label={label}>
  <canvas bind:this={canvas} width={side} height={side}></canvas>
</div>

<style>
  div {
    justify-self: center;
    width: min(20rem, 100%);
  }
  canvas {
    display: block;
    width: 100%;
    height: auto;
    border-radius: var(--radius);
  }
</style>
