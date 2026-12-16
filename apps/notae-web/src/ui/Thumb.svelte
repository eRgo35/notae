<script module lang="ts">
  // A score's first-page thumbnail, loaded from the core's data files once it scrolls near the
  // window. The images are kept as blob URLs until a snapshot no longer names them.

  /** The blob URL for each thumbnail name, as it loads. */
  // eslint-disable-next-line svelte/prefer-svelte-reactivity -- a cache, not state anything shows
  const urls = new Map<string, Promise<string | null>>();
  let read: (name: string) => Promise<Uint8Array | null> = async () => null;

  /** Where thumbnails are read from: the core's data files, through its Worker. */
  export function setThumbnailReader(reader: (name: string) => Promise<Uint8Array | null>): void {
    read = reader;
  }

  /** Lets go of the images whose names are not in [names]. */
  export function keepThumbnails(names: Set<string>): void {
    for (const [name, url] of urls) {
      if (names.has(name)) continue;
      urls.delete(name);
      void url.then((u) => u !== null && URL.revokeObjectURL(u));
    }
  }

  /** What each watched thumbnail does once it comes near the window. */
  // eslint-disable-next-line svelte/prefer-svelte-reactivity -- callbacks, not state anything shows
  const watched = new Map<Element, () => void>();
  let observer: IntersectionObserver | null = null;

  /** Calls [near] once [box] comes within 200 px of the window; one observer for every thumbnail (#166). */
  function whenNear(box: Element, near: () => void): () => void {
    observer ??= new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          const call = watched.get(entry.target);
          if (!entry.isIntersecting || call === undefined) continue;
          stopWatching(entry.target);
          call();
        }
      },
      { rootMargin: '200px' },
    );
    watched.set(box, near);
    observer.observe(box);
    return () => stopWatching(box);
  }

  function stopWatching(box: Element): void {
    watched.delete(box);
    observer?.unobserve(box);
  }

  function load(name: string): Promise<string | null> {
    let url = urls.get(name);
    if (url === undefined) {
      url = read(name).then((bytes) =>
        bytes === null
          ? null
          : URL.createObjectURL(
              new Blob([bytes as Uint8Array<ArrayBuffer>], { type: 'image/png' }),
            ),
      );
      urls.set(name, url);
      // Not there (yet): asked again next time.
      void url.then((u) => u === null && urls.get(name) === url && urls.delete(name));
    }
    return url;
  }
</script>

<script lang="ts">
  let { name }: { name: string | null } = $props();

  let box = $state<HTMLElement>();
  let near = $state(false);
  let src = $state<string | null>(null);

  $effect(() => {
    if (box === undefined) return;
    return whenNear(box, () => (near = true));
  });

  $effect(() => {
    src = null;
    if (!near || name === null) return;
    let live = true;
    void load(name).then(async (url) => {
      // Decoded before it shows, so the tile does not draw it half-decoded (W4).
      if (url !== null) {
        const image = new Image();
        image.src = url;
        await image.decode().catch(() => {});
      }
      if (live) src = url;
    });
    return () => {
      live = false;
    };
  });
</script>

<span class="thumb" bind:this={box}>
  {#if src !== null}<img {src} alt="" />{/if}
</span>

<style>
  .thumb {
    display: block;
    width: 100%;
    height: 100%;
  }
  img {
    display: block;
    width: 100%;
    height: 100%;
    object-fit: cover;
    object-position: top;
  }
</style>
