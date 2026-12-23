<script lang="ts">
  let { src, progress }: { src: string; progress: number } = $props();
  let canvas: HTMLCanvasElement;
  let image = $state<HTMLImageElement>();
  const pixels = $derived(6 * 2 ** Math.min(4, Math.floor(progress * 5)));

  $effect(() => {
    const cover = new Image();
    image = undefined;
    cover.onload = () => { image = cover; };
    cover.src = src;
    return () => { cover.onload = null; };
  });

  $effect(() => {
    canvas.width = canvas.height = pixels;
    if (image) canvas.getContext("2d")?.drawImage(image, 0, 0, pixels, pixels);
  });
</script>

<canvas bind:this={canvas} aria-label="Pochette pixelisée"></canvas>

<style>
  canvas { width: min(20vh, 160px); aspect-ratio: 1; image-rendering: pixelated; border-radius: 12px; }
</style>
