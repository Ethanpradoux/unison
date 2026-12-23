<script lang="ts">
  import { onMount, tick } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { Trophy, Users } from "@lucide/svelte";
  import { player } from "../player.svelte";
  import { togetherLeave } from "../api";
  import PixelCover from "./PixelCover.svelte";
  import type { SharedGame, BlindScore } from "../types";
  import Cover from "./Cover.svelte";

  let { game }: { game: SharedGame } = $props();
  let me = $state("");
  let now = $state(0);
  let input = $state("");
  let field = $state<HTMLInputElement>();
  let pending = $state<number | null>(null);
  const hosting = $derived(player.together.state === "hosting" || player.together.state === "idle");
  const round = $derived(game.rounds[game.round]);
  const mine = $derived(game.guesses.find(g => g.memberId === me));
  const guessing = $derived(game.phase === "GUESS");
  const lives = $derived(3 - (game.scores.find(s => s.memberId === me)?.history.filter(ok => !ok).length ?? 0));
  const out = $derived(game.config.challenge === "survival" && lives <= 0);
  const ready = $derived(!out && guessing && now >= game.roundStartMs && now < game.deadlineMs);
  const remaining = $derived(Math.max(0, game.deadlineMs - now));
  const clip = $derived(game.deadlineMs - game.roundStartMs);
  const average = (s: BlindScore) => s.correct ? Math.floor(s.correctTimeMs / s.correct) : Infinity;
  const ranking = $derived([...game.scores].sort((a,b) =>
    b.points - a.points || b.correct - a.correct || average(a) - average(b)));
  const teams = $derived(["A","B"].map((label, index) => {
    const members = game.scores.filter((_,i) => i % 2 === index);
    return { label, members, points: members.reduce((sum,s) => sum + s.points, 0) / Math.max(1,members.length) };
  }).sort((a,b) => b.points - a.points));

  onMount(() => {
    let offset = 0;
    async function sync() {
      const [id, hostTime] = await invoke<[string, number]>("blind_context");
      me = id;
      offset = hostTime - performance.now();
      now = hostTime;
    }
    player.nowPlayingOpen = false;
    sync();
    const clock = setInterval(() => { if (me) now = performance.now() + offset; }, 80);
    const refresh = setInterval(sync, 3000);
    return () => { clearInterval(clock); clearInterval(refresh); };
  });

  $effect(() => {
    if (game.roundStartMs) { input = ""; pending = null; }
  });
  $effect(() => { if (ready && game.config.expert && !mine) tick().then(() => field?.focus()); });

  async function answer(choice: number) {
    if (!ready || !me || mine || pending !== null) return;
    const text = game.config.expert ? input.trim() : undefined;
    if (game.config.expert && !text) return;
    pending = choice;
    try { await player.cmd({ t: "blindAnswer", round: game.round, choice, text }); }
    catch (e) { pending = null; player.toast(String(e)); }
  }
  function key(e: KeyboardEvent) {
    if (!game.config.expert && !e.repeat && !e.ctrlKey && !e.altKey && !e.metaKey && /^[1-9]$/.test(e.key) && Number(e.key) <= (round?.choices.length ?? 0)) answer(Number(e.key)-1);
  }
  async function leave() {
    const question = !hosting ? "Quitter la session ?" : player.shared ? "Arrêter la partie pour tout le monde ?" : "Arrêter la partie ?";
    if (game.phase !== "DONE" && !confirm(question)) return;
    if (hosting) await invoke("shared_blind_end");
    else await togetherLeave();
  }
</script>

<svelte:window onkeydown={key} />
<div class="arena">
  <header>
    <strong><Users size={18} /> {player.shared ? "Ensemble · " + player.snap.members.length : "Solo"}</strong>
    <span>{game.phase === "DONE" ? "Résultats" : `Manche ${game.round + 1} / ${game.rounds.length}`}</span>
    <button class="btn" onclick={leave}>{hosting ? game.phase === "DONE" ? "Terminer" : "Arrêter" : "Quitter la session"}</button>
  </header>
  <div class="stage">
    <section>
      {#if game.phase === "DONE"}
        <Trophy size={58} />
        <h1>Classement final</h1>
        {#if game.config.teams}
          {#each teams as team}
            <h2>Équipe {team.label} · {Math.floor(team.points)} pts en moyenne</h2>
            <p>{team.members.map(s => s.name).join(", ")}</p>
          {/each}
        {:else if ranking.length}
          <h2>{ranking[0].name} · {ranking[0].points} pts</h2>
        {/if}
        {#if !hosting}<p class="muted">L’hôte peut relancer une partie.</p>{/if}
      {:else if !round || !me}
        <h2>Synchronisation…</h2>
      {:else if guessing}
        {#if now < game.roundStartMs}
          <h2>Prêt à jouer ?</h2>
          <strong class="number">{Math.ceil((game.roundStartMs-now)/1000)}</strong>
        {:else}
          {#if game.config.challenge === "survival"}<b>{out ? "Éliminé · spectateur" : "♥ " + lives}</b>{/if}
          {#if game.config.challenge === "blitz"}<b>Blitz · {Math.max(0, Math.ceil((30000 - game.blitzUsedMs - clip + remaining) / 1000))} s</b>{/if}
          {#if game.config.challenge === "pixel"}<PixelCover src={round.track.cover} progress={1 - remaining / clip} />{/if}
          <strong class="number">{Math.ceil(remaining/1000)}</strong>
          <progress value={remaining} max={clip}></progress>
          <h1>{game.config.challenge === "pixel" ? "Quel album ?" : round.prompt || (game.config.artistOnly ? "Qui chante ?" : "Quel est ce titre ?")}</h1>
          {#if game.config.expert}
            <form onsubmit={e => { e.preventDefault(); answer(-1); }}>
              <input bind:this={field} bind:value={input} maxlength="256" placeholder={round.prompt ? "Mot manquant" : "Titre"} aria-label={round.prompt ? "Mot manquant" : "Titre"} autocomplete="off" disabled={!ready || !!mine} />
              <button class="btn primary" disabled={!ready || !!mine || !input.trim() || pending !== null}>Valider</button>
            </form>
          {:else}
            <div class="choices">
              {#each round.choices as label, i}
                <button class="btn" class:chosen={(mine?.choice ?? pending) === i}
                  disabled={!ready || !!mine || pending !== null} onclick={() => answer(i)}><b>{i+1}</b>{label}</button>
              {/each}
            </div>
          {/if}
          <p aria-live="polite">{mine ? "Réponse envoyée · " : ""}{game.guesses.length}/{player.snap.members.length} réponses</p>
        {/if}
      {:else}
        <Cover src={round.track.cover} size={160} radius={18} />
        {#if game.config.challenge === "pixel"}<h2>{round.track.album}</h2>{/if}
        <h1>{round.track.title}</h1><p>{round.track.artist}</p>
        {#if round.prompt}<h2>{round.choices[round.correct]}</h2>{/if}
        <h2>{mine?.points ? `+${mine.points} pts` : mine ? "Raté" : "Temps écoulé"}</h2>
        <p class="muted">Suite dans {Math.ceil(remaining/1000)} s</p>
      {/if}
    </section>
    <aside class="glass">
      <h2>Classement</h2>
      {#each ranking as score, i (score.memberId)}
        <div class="score" class:self={score.memberId === me}>
          <b>{i+1}</b>
          <span class="ellipsis">{score.name}{score.memberId === me ? " (toi)" : ""}
            <small>{#if game.config.teams}Équipe {game.scores.indexOf(score)%2 ? "B" : "A"} · {/if}{score.correct}/{score.history.length} correctes</small>
          </span>
          <strong>{score.points} pts</strong>
        </div>
      {/each}
    </aside>
  </div>
</div>

<style>
  .arena { position: fixed; inset: 0; z-index: 150; display: flex; flex-direction: column; overflow: auto; background: radial-gradient(ellipse at 30% 0%, #382682, #0b0b14 75%); }
  header, header strong, form, .score { display: flex; align-items: center; gap: 12px; }
  header { justify-content: space-between; padding: 18px 28px; }
  .stage { flex: 1; display: grid; grid-template-columns: minmax(0, 1fr) clamp(240px, 26vw, 360px); gap: 4vw; align-items: center; padding: 2vh 4vw 6vh; }
  section { display: flex; flex-direction: column; align-items: center; text-align: center; gap: 16px; overflow-wrap: anywhere; }
  .number { font-size: 64px; line-height: 1; font-variant-numeric: tabular-nums; }
  progress { width: 75%; accent-color: var(--c1); }
  .choices { display: grid; width: 100%; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
  .choices button { min-height: 74px; white-space: normal; text-align: left; justify-content: start; height: auto; }
  .chosen, .self { background: color-mix(in srgb, var(--c1) 35%, transparent); }
  input { padding: 14px; background: var(--surface-3); border-radius: 12px; color: inherit; user-select: text; }
  aside { padding: 18px; border-radius: 24px; max-height: 70vh; overflow-y: auto; }
  aside h2 { margin: 0 0 12px 10px; }
  .score { padding: 12px 10px; border-radius: 12px; }
  .score span { flex: 1; }
  small { display: block; color: var(--muted); margin-top: 3px; }
</style>
