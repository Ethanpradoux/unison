<script lang="ts">
  import { ListMusic, Plus } from "@lucide/svelte";
  import * as api from "../api";
  import { player } from "../player.svelte";
  import { plural } from "../format";
  import type { PlaylistSummary, Track } from "../types";

  let { tracks, album, above = false, onchoose }: {
    tracks: Track[];
    album?: string;
    above?: boolean;
    onchoose?: () => void;
  } = $props();

  let root: HTMLDivElement;
  let lists = $state<Promise<PlaylistSummary[]> | null>(null);
  const label = $derived(album ? "Ajouter l’album à une playlist" : "Ajouter à une playlist");

  async function choose(pid?: number) {
    const items = tracks;
    const name = (album || items[0].title).slice(0, 40);
    lists = null;
    onchoose?.();
    try {
      const target = pid ?? await api.createPlaylist(name);
      const n = await api.addToPlaylist(target, items);
      if (pid === undefined) player.toast(`Playlist « ${name} » créée`);
      else player.toast(n ? `${plural(n, "titre", "titres")} dans la playlist` : "Déjà dans la playlist");
    } catch (e) {
      player.toast(String(e));
    }
  }
</script>

<svelte:window
  onpointerdown={(e) => { if (lists && !root.contains(e.target as Node)) lists = null; }}
  onkeydown={(e) => { if (e.key === "Escape") lists = null; }}
/>

<div class="pl" bind:this={root}>
  <button class="icon-btn" onclick={() => lists = lists ? null : api.playlists()}
    aria-label={label} title={label} aria-expanded={!!lists} disabled={!tracks.length}>
    <ListMusic size={18} />
  </button>
  {#if lists}
    <div class="pop" class:above>
      <button onclick={() => choose()}><Plus size={16} />Nouvelle playlist</button>
      {#await lists}
        <span class="muted">Chargement…</span>
      {:then playlists}
        {#each playlists as p (p.pid)}
          <button onclick={() => choose(p.pid)}><span class="ellipsis">{p.name}</span><span class="muted">{p.count}</span></button>
        {/each}
      {:catch}
        <span class="muted">Impossible de charger les playlists.</span>
      {/await}
    </div>
  {/if}
</div>

<style>
  .pl { position: relative; }
  .pop { position: absolute; z-index: 4; top: calc(100% + 8px); right: 0; width: 240px; max-height: 260px; overflow: auto; padding: 6px; border-radius: 16px; background: rgba(24,24,34,0.98); border: 1px solid var(--line); box-shadow: 0 24px 60px -10px rgba(0,0,0,0.8); }
  .pop.above { top: auto; bottom: calc(100% + 14px); right: 50%; transform: translateX(50%); }
  .pop button { display: flex; align-items: center; gap: 10px; width: 100%; padding: 9px 12px; border-radius: 10px; font-weight: 600; text-align: left; }
  .pop button:hover { background: var(--surface-3); }
  .pop .muted { margin-left: auto; font-size: 12px; }
</style>
