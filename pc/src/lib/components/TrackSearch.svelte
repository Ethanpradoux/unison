<script lang="ts">
  import { matchingIndices } from "../trackSearch";
  import { tick, type Snippet } from "svelte";
  import { Search, X } from "@lucide/svelte";
  import type { Track } from "../types";

  let { tracks, children }: { tracks: Track[]; children: Snippet<[number]> } = $props();
  let query = $state("");
  let open = $state(false);
  let input = $state<HTMLInputElement>();
  let toggle = $state<HTMLButtonElement>();

  const indices = $derived(matchingIndices(tracks, query));

  async function change(show: boolean) {
    open = show;
    query = "";
    await tick();
    if (show) input?.focus();
    else toggle?.focus();
  }
</script>

<div class="search">
  {#if open}
    <Search size={18} />
    <input bind:this={input} type="search" bind:value={query} placeholder="Titre, artiste ou album"
      aria-label="Rechercher dans cette liste" onkeydown={e => { if (e.key === "Escape") change(false); }} />
    <span class="muted" aria-live="polite">{indices.length} / {tracks.length}</span>
    <button class="icon-btn" onclick={() => change(false)} aria-label="Fermer la recherche"><X size={18} /></button>
  {:else}
    <button class="btn" bind:this={toggle} onclick={() => change(true)}><Search size={17} />Rechercher</button>
  {/if}
</div>
{#each indices as i (i)}
  {@render children(i)}
{:else}
  {#if tracks.length}<p class="muted">Aucun titre ne correspond à cette recherche.</p>{/if}
{/each}

<style>
  .search { display: flex; align-items: center; gap: 12px; margin-bottom: 16px; }
  input { flex: 1; min-width: 0; max-width: 460px; padding: 11px 16px; border-radius: 24px; background: var(--surface); border: 1px solid var(--line); color: inherit; user-select: text; }
  input:focus { outline: 2px solid var(--c1); }
</style>
