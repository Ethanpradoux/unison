<script lang="ts">
  import { untrack } from "svelte";
  import Slider from "./Slider.svelte";
  import { player } from "../player.svelte";
  import { duration } from "../format";
  /** Faux quand la barre n'est pas à l'écran (lecteur plein écran fermé) : elle ne se met plus à jour. */
  let { active = true }: { active?: boolean } = $props();
  let pos = $state(0);
  let raf = 0;
  let scrubbing = $state(false);
  let scrub = $state(0);
  const total = $derived(player.current?.durationMs ?? 0);
  // À chaque image pendant la lecture ; à l'arrêt, quelques fois par seconde suffisent (une recherche, un titre qui charge).
  $effect(() => {
    if (!active) return;
    const update = () => { if (!scrubbing) pos = player.position(); };
    untrack(update);
    if (!player.playing) {
      const id = setInterval(update, 250);
      return () => clearInterval(id);
    }
    const loop = () => { update(); raf = requestAnimationFrame(loop); };
    raf = requestAnimationFrame(loop);
    return () => cancelAnimationFrame(raf);
  });
</script>

<div class="progress">
  <span class="time">{duration(scrubbing ? scrub : pos)}</span>
  <Slider value={pos} max={total || 1} step={5000} label="Position" oninput={(v) => { scrubbing = true; scrub = v; }} onchange={(v) => { scrubbing = false; player.seek(v); }} />
  <span class="time r">{duration(total)}</span>
</div>

<style>
  .progress { display: flex; align-items: center; gap: 12px; width: 100%; }
  .time { font-size: 12px; font-variant-numeric: tabular-nums; color: var(--muted); width: 40px; }
  .r { text-align: right; }
</style>
