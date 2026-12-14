<script lang="ts">
  // The inside of the scanning dialog (QrScanScreen.kt): the back camera with a square to aim with, and a hint. Every
  // 300 ms a frame goes, in grey, to [decode]; the first code it reads goes to [onPayload]. No camera, or no
  // permission for it, calls [onDenied]. The camera stops when this goes.
  import { onMount } from 'svelte';
  import type { QrPayload } from '../lib/core/types';
  import { t } from '../lib/i18n';

  let {
    decode,
    onPayload,
    onDenied,
  }: {
    decode: (gray: Uint8Array, width: number, height: number) => Promise<QrPayload | null>;
    onPayload: (payload: QrPayload) => void;
    onDenied: () => void;
  } = $props();

  const FRAME_MS = 300;

  let video: HTMLVideoElement;

  onMount(() => {
    const frame = document.createElement('canvas');
    let stream: MediaStream | null = null;
    let timer: ReturnType<typeof setInterval> | undefined;
    let reading = false;
    let closed = false;

    function close(): void {
      closed = true;
      clearInterval(timer);
      stream?.getTracks().forEach((track) => track.stop());
    }

    async function read(): Promise<void> {
      const { videoWidth: width, videoHeight: height } = video;
      if (reading || width === 0 || height === 0) return;
      frame.width = width;
      frame.height = height;
      const context = frame.getContext('2d', { willReadFrequently: true });
      if (context === null) return;
      context.drawImage(video, 0, 0);
      const rgba = context.getImageData(0, 0, width, height).data;
      const gray = new Uint8Array(width * height);
      for (let i = 0; i < gray.length; i++)
        gray[i] = (299 * rgba[4 * i]! + 587 * rgba[4 * i + 1]! + 114 * rgba[4 * i + 2]!) / 1000;
      reading = true;
      const payload = await decode(gray, width, height);
      reading = false;
      if (payload === null || closed) return;
      close();
      onPayload(payload);
    }

    async function open(): Promise<void> {
      try {
        stream = await navigator.mediaDevices.getUserMedia({
          video: { facingMode: 'environment' },
        });
        // Closed while the browser was asking.
        if (closed) return close();
        video.srcObject = stream;
        await video.play();
        if (!closed) timer = setInterval(() => void read(), FRAME_MS);
      } catch (error) {
        if (closed) return;
        console.warn('notae: no camera:', error);
        close();
        onDenied();
      }
    }

    void open();
    return close;
  });
</script>

<div class="camera">
  <video bind:this={video} muted playsinline></video>
  <div class="aim"></div>
</div>
<p class="message">{t('sync_scan_hint')}</p>

<style>
  .camera {
    display: grid;
    place-items: center;
    aspect-ratio: 4 / 3;
    overflow: hidden;
    border-radius: var(--radius);
    background: #000000;
  }
  .camera > * {
    grid-area: 1 / 1;
  }
  video {
    width: 100%;
    height: 100%;
    object-fit: contain;
  }
  .aim {
    z-index: 1;
    height: 60%;
    aspect-ratio: 1;
    border: 3px solid #ffffff;
    border-radius: var(--radius);
  }
</style>
