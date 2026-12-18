<script lang="ts">
  import { page } from "$app/state";
  import { Play, Shuffle, Plus, Heart, Download, Trash2, TriangleAlert } from "@lucide/svelte";
  import { listen } from "@tauri-apps/api/event";
  import { onMount } from "svelte";
  import * as api from "$lib/api";
  import { player } from "$lib/player.svelte";
  import TrackSearch from "$lib/components/TrackSearch.svelte";
  import TrackRow from "$lib/components/TrackRow.svelte";
  import Card from "$lib/components/Card.svelte";
  import Cover from "$lib/components/Cover.svelte";
  import { plural, longDuration } from "$lib/format";
  import type { PlaylistSummary, Saved, Subscription, Track } from "$lib/types";

  const tab = $derived(page.params.tab ?? "favorites");
  const titles: Record<string, string> = { favorites: "Favoris", playlists: "Playlists", albums: "Albums & playlists", artists: "Artistes suivis", downloads: "Téléchargements" };

  let favs = $state<Track[]>([]);
  const artwork = $derived.by(() => {
    const covers = new Set<string>();
    for (const track of favs) {
      if (track.cover) covers.add(track.cover);
      if (covers.size === 4) break;
    }
    return [...covers];
  });
  const total = $derived(favs.reduce((sum, t) => sum + Math.max(0, t.durationMs), 0));
  let lists = $state<PlaylistSummary[]>([]);
  let albums = $state<Saved[]>([]);
  let artists = $state<Subscription[]>([]);
  let dls = $state<api.DownloadRow[]>([]);
  let naming = $state(false);
  let name = $state("");

  $effect(() => {
    const t = tab;
    player.libraryVersion;
    if (t === "favorites") api.favorites().then((v) => (favs = v));
    else if (t === "playlists") api.playlists().then((v) => (lists = v));
    else if (t === "albums") api.saved().then((v) => (albums = v));
    else if (t === "artists") api.subscriptions().then((v) => (artists = v));
    else if (t === "downloads") api.downloads().then((v) => (dls = v));
  });

  onMount(() => {
    let un: (() => void) | undefined;
    listen<{ id: string; state: number; bytes: number; total: number }>("downloads", (e) => {
      const p = e.payload;
      dls = dls.map((d) => (d.track.id === p.id ? { ...d, state: p.state, bytes: p.bytes, totalBytes: p.total || d.totalBytes } : d));
      if (p.state === 3 || p.state === 4) api.downloads().then((v) => (dls = v));
    }).then((u) => (un = u));
    return () => un?.();
  });
  const done = $derived(dls.filter((d) => d.state === 3).map((d) => d.track));
  const mb = (n: number) => (n / 1048576).toFixed(1) + " Mo";
  const favCtx = { key: "fav", kind: "favorites", title: "Favoris", subtitle: "", thumbnail: "" };

  async function unfavorite(tracks: Track[]) {
    for (const t of tracks) if (player.isFav(t.id)) await api.toggleFavorite(t);
    await player.refreshFavorites();
    favs = await api.favorites();
    player.toast("Retiré des favoris");
  }

  async function create() {
    if (!name.trim()) return;
    const pid = await api.createPlaylist(name);
    name = ""; naming = false;
    lists = await api.playlists();
    location.assign(`/playlist/${pid}`);
  }
</script>

<div class="page">
  {#if tab === "favorites" && favs.length}
    <header class="favorites">
      <div class="art" class:mosaic={artwork.length === 4} aria-hidden="true">
        {#each artwork.length === 4 ? artwork : artwork.slice(0, 1) as src}
          <Cover {src} size="100%" radius={0} />
        {/each}
        <span><Heart size={24} fill="currentColor" /></span>
      </div>
      <div class="details">
        <h1>Favoris</h1>
        <p>{plural(favs.length, "titre", "titres")}{total > 0 ? " · " + longDuration(total) : ""}</p>
      <div class="acts">
        <button class="btn primary" onclick={() => player.play(favs, 0, false, favCtx)}><Play size={18} fill="currentColor" />Lire</button>
        <button class="btn" onclick={() => player.play(favs, 0, true, favCtx)}><Shuffle size={17} />Aléatoire</button>
      </div>
      </div>
    </header>
  {:else}
  <div class="page-head">
    <h1>{titles[tab] ?? "Bibliothèque"}</h1>
    {#if tab === "downloads" && done.length}
      <div class="acts"><button class="btn primary" onclick={() => player.play(done, 0, false, { key: "dl", kind: "downloads", title: "Téléchargements", subtitle: "", thumbnail: "" })}><Play size={18} fill="currentColor" />Lire</button></div>
    {/if}
    {#if tab === "playlists"}
      <button class="btn primary" onclick={() => (naming = true)}><Plus size={18} />Nouvelle playlist</button>
    {/if}
  </div>
  {/if}

  {#if tab === "favorites"}
    {#if favs.length}
      <TrackSearch tracks={favs}>
        {#snippet children(i)}
          {@const t = favs[i]}
          {#key t.id}
          <TrackRow track={t} index={i} onplay={() => player.play(favs, i, false, favCtx)} extra={[{ label: "Retirer des favoris", danger: true, run: () => unfavorite([t]) }]} removal={{ label: "Retirer des favoris", item: t, run: unfavorite }} />
          {/key}
        {/snippet}
      </TrackSearch>
    {:else}
      <div class="empty"><Heart size={42} /><h2>Aucun favori pour l'instant</h2><p class="muted">Appuie sur le cœur d'un titre pour le retrouver ici.</p></div>
    {/if}
  {:else if tab === "playlists"}
    {#if naming}
      <form class="naming glass" onsubmit={(e) => { e.preventDefault(); create(); }}>
        <input placeholder="Nom de la playlist" bind:value={name} />
        <button class="btn primary" type="submit">Créer</button>
        <button class="btn ghost" type="button" onclick={() => (naming = false)}>Annuler</button>
      </form>
    {/if}
    <div class="grid">
      {#each lists as p (p.pid)}<Card title={p.name} subtitle={plural(p.count, "titre", "titres")} image={p.cover ?? ""} href="/playlist/{p.pid}" />{/each}
    </div>
    {#if !lists.length && !naming}<div class="empty"><h2>Pas encore de playlist</h2><p class="muted">Crée-en une pour ranger tes titres préférés.</p></div>{/if}
  {:else if tab === "albums"}
    <div class="grid">
      {#each albums as a (a.browseId)}<Card title={a.title} subtitle={a.subtitle} image={a.thumbnail} href="/collection/{encodeURIComponent(a.browseId)}" />{/each}
    </div>
    {#if !albums.length}<div class="empty"><h2>Rien d'enregistré</h2><p class="muted">Enregistre un album ou une playlist depuis sa page.</p></div>{/if}
  {:else if tab === "artists"}
    <div class="grid">
      {#each artists as a (a.browseId)}<Card title={a.name} subtitle="Artiste" image={a.thumbnail} round href="/artist/{encodeURIComponent(a.browseId)}" />{/each}
    </div>
    {#if !artists.length}<div class="empty"><h2>Aucun artiste suivi</h2><p class="muted">Suis un artiste depuis sa page pour nourrir ton accueil et la radio.</p></div>{/if}
  {:else}
    {#each dls as d, i (d.track.id)}
      <div class="dl">
        <div class="main">
          <TrackRow track={d.track} index={i} showAlbum={false} onplay={() => d.state === 3 && player.play(done, done.findIndex((t) => t.id === d.track.id))} />
          {#if d.state === 1 || d.state === 0}<div class="bar"><i style="width:{d.totalBytes ? (d.bytes / d.totalBytes) * 100 : 5}%"></i></div>{/if}
        </div>
        <span class="st muted">
          {#if d.state === 3}{mb(d.totalBytes)}{:else if d.state === 4}<TriangleAlert size={15} /> Échec{:else if d.state === 0}En attente{:else}{mb(d.bytes)}{/if}
        </span>
        <button class="icon-btn" aria-label="Supprimer" onclick={async () => { await api.deleteDownload(d.track.id); dls = dls.filter((x) => x.track.id !== d.track.id); }}><Trash2 size={17} /></button>
      </div>
    {:else}
      <div class="empty"><Download size={42} /><h2>Aucun téléchargement</h2><p class="muted">Utilise le menu ⋮ d'un titre ou le bouton de téléchargement d'un album pour l'écouter hors ligne.</p></div>
    {/each}
  {/if}
</div>

<style>
  .favorites {
    display: flex; flex-wrap: wrap; align-items: center; gap: 24px; padding: 24px; margin-bottom: 18px;
    background: radial-gradient(ellipse at top left, #e74d8652, transparent 70%), linear-gradient(110deg, #71305233, #8562ee1a);
    border: 1px solid #ef91c029; border-radius: 24px;
  }
  .art {
    display: grid; position: relative; width: clamp(110px, 16vw, 168px); aspect-ratio: 1;
    overflow: hidden; border-radius: 17px; box-shadow: 0 10px 24px #17021738;
    background: linear-gradient(140deg, #ea5086, #7440ca);
  }
  .mosaic { grid-template: repeat(2, minmax(0, 1fr)) / repeat(2, minmax(0, 1fr)); gap: 2px; }
  .art span {
    display: grid; place-items: center; position: absolute; inset: 0; margin: auto;
    width: 48px; height: 48px; border-radius: 50%; color: white; background: #c52565; box-shadow: 0 3px 14px #280c1b66;
  }
  .details h1 { font-size: clamp(32px, 4vw, 56px); letter-spacing: -0.04em; line-height: 1.1; }
  .details p { margin: 6px 0 16px; color: var(--muted); font-variant-numeric: tabular-nums; }
  .favorites .acts { flex-wrap: wrap; }
  @media (max-width: 850px) {
    .favorites { gap: 14px; padding: 16px; }
    .art { width: 92px; }
  }
  .acts { display: flex; gap: 10px; }
  .dl { display: flex; align-items: center; gap: 10px; } .dl .main { flex: 1; position: relative; min-width: 0; } .st { font-size: 12px; width: 84px; text-align: right; display: flex; gap: 5px; align-items: center; justify-content: flex-end; }
  .bar { position: absolute; left: 10px; right: 10px; bottom: 0; height: 3px; border-radius: 3px; background: var(--surface-2); overflow: hidden; } .bar i { display: block; height: 100%; background: linear-gradient(90deg, var(--c1), var(--c2)); transition: width 0.3s; }
  .grid { display: grid; grid-template-columns: repeat(auto-fill, 176px); gap: 28px 24px; padding: 10px; }
  .empty { display: flex; flex-direction: column; align-items: center; text-align: center; gap: 10px; padding: 100px 0; color: var(--faint); } .empty h2 { color: var(--text); }
  .naming { display: flex; gap: 10px; padding: 12px; border-radius: 999px; max-width: 560px; margin-bottom: 24px; }
  .naming input { flex: 1; background: none; border: none; outline: none; padding: 0 14px; font-weight: 600; font-size: 16px; user-select: text; }
</style>
