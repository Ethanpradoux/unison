<script lang="ts">
  import { untrack } from "svelte";
  import { player } from "../player.svelte";
  import type { LyricLine } from "../types";
  import { Mic2 } from "@lucide/svelte";

  let box: HTMLDivElement;
  let active = $state(-1);
  let userUntil = 0;
  const lyr = $derived(player.lyrics);

  function indexAt(lines: LyricLine[], pos: number) {
    let lo = 0, hi = lines.length - 1, ans = -1;
    while (lo <= hi) { const m = (lo + hi) >> 1; if (lines[m].timeMs <= pos) { ans = m; lo = m + 1; } else hi = m - 1; }
    return ans;
  }

  function scrollTo(i: number, smooth = true) {
    const el = box?.querySelector<HTMLElement>(`[data-i="${i}"]`);
    if (!el) return;
    box.scrollTo({ top: el.offsetTop - box.clientHeight * 0.38 + el.clientHeight / 2, behavior: smooth ? "smooth" : "instant" });
  }

  // Ligne en cours et ses mots, gardés tant qu'elle ne change pas : rien à rechercher dans la page à chaque image.
  let lineEl: HTMLElement | null = null;
  let wordEls: NodeListOf<HTMLElement> | null = null;

  $effect(() => {
    lyr;
    active = -1;
    lineEl = null;
    wordEls = null;
    if (box) box.scrollTop = 0;
  });

  function frame() {
    const l = player.lyrics;
    if (!l || !l.synced || !box) return;
    const pos = player.position();
    const i = indexAt(l.lines, pos);
    if (i !== active || (lineEl && !lineEl.isConnected)) {
      const changed = i !== active;
      active = i;
      lineEl = i >= 0 ? box.querySelector<HTMLElement>(`[data-i="${i}"]`) : null;
      wordEls = lineEl ? lineEl.querySelectorAll<HTMLElement>(".w") : null;
      if (changed && performance.now() > userUntil && i >= 0) scrollTo(i);
    }
    if (i < 0 || !lineEl) return;
    const line = l.lines[i];
    if (line.words && wordEls) {
      for (let k = 0; k < line.words.length; k++) {
        const w = line.words[k];
        const p = Math.max(0, Math.min(1, (pos - w.startMs) / Math.max(1, w.endMs - w.startMs)));
        wordEls[k]?.style.setProperty("--p", p >= 1 ? "calc(100% + 0.6em)" : `${(p * 100).toFixed(1)}%`);
      }
    } else {
      const next = l.lines[i + 1]?.timeMs ?? line.timeMs + 5000;
      lineEl.style.setProperty("--p", `${Math.min(100, Math.max(0, ((pos - line.timeMs) / (next - line.timeMs)) * 100)).toFixed(1)}%`);
    }
  }

  // Le chant n'est suivi que lecteur ouvert : fermé, il reste monté mais caché sous l'écran. À chaque image pendant la
  // lecture ; à l'arrêt, quelques fois par seconde suffisent pour suivre une recherche.
  $effect(() => {
    if (!player.nowPlayingOpen) return;
    untrack(frame);
    if (!player.playing) {
      const id = setInterval(frame, 250);
      return () => clearInterval(id);
    }
    let raf = 0;
    const loop = () => { frame(); raf = requestAnimationFrame(loop); };
    raf = requestAnimationFrame(loop);
    return () => cancelAnimationFrame(raf);
  });

  function userScroll() { userUntil = performance.now() + 3500; }
</script>

<div class="lyrics" bind:this={box} onwheel={userScroll} ontouchmove={userScroll} role="region" aria-label="Paroles">
  {#if player.lyricsState === "loading"}
    <div class="state"><div class="dots"><i></i><i></i><i></i></div>Recherche des paroles…</div>
  {:else if player.lyricsState === "none" || !lyr}
    <div class="state"><Mic2 size={34} />Pas de paroles pour ce titre</div>
  {:else}
    <div class="pad"></div>
    {#each lyr.lines as line, i (i)}
      {#if !line.text.trim()}
        <div class="interlude" class:on={i === active} data-i={i}><i></i><i></i><i></i></div>
      {:else}
        <button class="line" class:active={i === active} class:past={lyr.synced && i < active} class:plain={!lyr.synced} data-i={i}
          onclick={() => lyr.synced && player.seek(line.timeMs)}>
          {#if line.words}{#each line.words as w}<span class="w"><span>{w.text}</span><span class="hi" aria-hidden="true">{w.text}</span></span>{/each}{:else}<span class="lw"><span>{line.text}</span><span class="hi" aria-hidden="true">{line.text}</span></span>{/if}
        </button>
      {/if}
    {/each}
    <div class="src muted">Paroles · {lyr.source}</div>
    <div class="pad"></div>
  {/if}
</div>

<style>
  .lyrics { height: 100%; overflow-y: auto; padding: 0 8px; mask-image: linear-gradient(transparent, #000 12%, #000 80%, transparent); -webkit-mask-image: linear-gradient(transparent, #000 12%, #000 80%, transparent); scrollbar-width: none; }
  .lyrics::-webkit-scrollbar { display: none; }
  .pad { height: 40%; }
  .state { height: 100%; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 14px; color: var(--muted); font-weight: 650; }
  .line { display: block; width: 100%; text-align: left; font-size: clamp(26px, 3vw, 40px); font-weight: 800; letter-spacing: -0.02em; line-height: 1.22; padding: 9px 4px; opacity: 0.32;
    transform-origin: left center; transform: scale(0.94); transition: opacity 0.45s var(--ease), transform 0.5s var(--ease); cursor: pointer; }
  .line:hover { opacity: 0.6; }
  .line.past { opacity: 0.4; }
  .line.active { opacity: 1; transform: scale(1); }
  .line.plain { opacity: 0.85; transform: none; font-size: 22px; font-weight: 650; cursor: default; padding: 5px 4px; }
  /* Le surlignage du chant est une copie blanche du texte (.hi), révélée par clip-path : pas de background-clip: text ni de
     filtre, que WebKitGTK repeint mal à chaque image (des carrés cachaient des bouts). Les deux copies sont dans la même case
     d'une grille : en position absolue, WebKitGTK décalait la copie blanche et le texte gris dépassait dessous. */
  .w, .lw { display: inline-grid; white-space: pre-wrap; color: rgba(255,255,255,0.55); --p: 0%; }
  .lw { display: grid; }
  .w > span, .lw > span { grid-area: 1 / 1; }
  .hi { color: #fff; pointer-events: none; clip-path: inset(-0.6em calc(100% - var(--p)) -0.6em -0.6em); }
  .line.past .w, .line.plain .w, .line.past .lw, .line.plain .lw { --p: 100%; }
  .line:not(.active) .w { color: #fff; }
  .line:not(.active) .w .hi { display: none; }
  /* Le halo n'est que sur la copie blanche (opaque) : sur le texte gris translucide, l'ombre transparaissait à travers les
     lettres. Le clip-path déborde de 0.6em pour ne pas couper le halo, et un mot fini passe --p au-delà de 100%. */
  .line.active .w .hi { text-shadow: 0 0 14px color-mix(in srgb, var(--c1) 70%, transparent), 0 0 4px rgba(255,255,255,0.35); }
  .interlude { display: flex; gap: 8px; padding: 14px 6px; opacity: 0.25; height: 52px; align-items: center; transition: opacity 0.4s; }
  .interlude.on { opacity: 1; }
  .interlude i { width: 11px; height: 11px; border-radius: 50%; background: #fff; }
  .interlude.on i { animation: breathe 1.6s ease-in-out infinite; }
  .interlude.on i:nth-child(2) { animation-delay: 0.2s; } .interlude.on i:nth-child(3) { animation-delay: 0.4s; }
  @keyframes breathe { 0%, 100% { transform: scale(0.7); opacity: 0.5; } 50% { transform: scale(1.15); opacity: 1; } }
  .dots { display: flex; gap: 7px; } .dots i { width: 9px; height: 9px; border-radius: 50%; background: var(--muted); animation: breathe 1.2s infinite; } .dots i:nth-child(2) { animation-delay: 0.15s; } .dots i:nth-child(3) { animation-delay: 0.3s; }
  .src { font-size: 12px; padding: 30px 4px; }
</style>
