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
    const observer = new IntersectionObserver(
      (entries) => {
        if (!entries.some((entry) => entry.isIntersecting)) return;
        near = true;
        observer.disconnect();
      },
      { rootMargin: '200px' },
    );
    observer.observe(box);
    return () => observer.disconnect();
  });

  $effect(() => {
    src = null;
    if (!near || name === null) return;
    let live = true;
    void load(name).then((url) => {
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
