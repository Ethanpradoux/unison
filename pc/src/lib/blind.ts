/** Règles du blind test, portées de l'app Android. */
import type { Track } from "./types";

export const MIN_TRACKS = 4;
const CHOICES = 4;
export const REVEAL_MS = 7_000;
/** Titres essayés par manche de paroles demandée, au plus : chacun demande une recherche. */
export const LYRIC_TRIES = 4;
const MIN_OFFSET_MS = 10_000;

export interface Round {
  prompt?: string;
  track: Track;
  choices: string[];
  correct: number;
  /** Où l'extrait commence dans le titre. */
  offsetMs: number;
}

/** Résultat d'une manche. `elapsedMs` : temps de réponse. */
export interface Result { ok: boolean; elapsedMs: number; points: number }

const key = (t: Track) => `${t.title.trim().toLowerCase()}\u0000${t.artist.trim().toLowerCase()}`;
export const label = (t: Track) => (t.artist.trim() ? `${t.title} — ${t.artist}` : t.title);

/** Titres jouables, sans doublon. */
export function pool(tracks: Track[], clipMs = 10_000): Track[] {
  const seen = new Set<string>();
  return tracks.filter((t) => {
    if (!t.title.trim() || (t.durationMs > 0 && t.durationMs < clipMs + REVEAL_MS)) return false;
    const id = key(t);
    if (seen.has(id)) return false;
    seen.add(id);
    return true;
  });
}

function shuffle<T>(v: T[], random: () => number): T[] {
  const a = [...v];
  for (let i = a.length - 1; i > 0; i--) {
    const j = Math.floor(random() * (i + 1));
    [a[i], a[j]] = [a[j], a[i]];
  }
  return a;
}

/** Manches tirées au hasard, ou aucune s'il y a trop peu de titres. */
export function rounds(tracks: Track[], count: number, clipMs: number, random: () => number = Math.random): Round[] {
  const all = pool(tracks, clipMs);
  if (all.length < MIN_TRACKS) return [];
  return makeRounds(all, count, clipMs, random, false);
}

export function artistRounds(tracks: Track[], count: number, clipMs: number, random: () => number = Math.random) {
  const all = artistPool(tracks, clipMs);
  return all.length < MIN_TRACKS ? [] : makeRounds(all, count, clipMs, random, true);
}

function makeRounds(all: Track[], count: number, clipMs: number, random: () => number, artistOnly: boolean) {
  return shuffle(all, random).slice(0, Math.max(1, count)).map((track) => {
    // Des propositions d'autres artistes d'abord : elles se confondent moins avec la bonne.
    const rest = shuffle(all.filter((t) => key(t) !== key(track)), random);
    const same = (t: Track) => t.artist.toLowerCase() === track.artist.toLowerCase();
    const display = artistOnly ? (t: Track) => t.artist.trim() : label;
    const choices = [...rest.filter((t) => !same(t)), ...rest.filter(same)].slice(0, CHOICES - 1).map(display);
    const correct = Math.floor(random() * (choices.length + 1));
    choices.splice(correct, 0, display(track));
    // Pas l'intro, mais assez de marge pour toute la manche.
    const room = track.durationMs - (clipMs + REVEAL_MS + 2_000);
    const offsetMs = room <= MIN_OFFSET_MS ? 0 : MIN_OFFSET_MS + Math.floor(random() * (room - MIN_OFFSET_MS));
    return { track, choices, correct, offsetMs };
  });
}

/** 1 000 points pour une réponse immédiate, 100 à la dernière seconde. */
export function points(elapsedMs: number, clipMs: number): number {
  const remaining = 1 - Math.min(Math.max(elapsedMs, 0), clipMs) / clipMs;
  return 100 + Math.round(900 * remaining);
}

export function summary(results: Result[]) {
  const good = results.filter((r) => r.ok);
  let run = 0;
  let bestStreak = 0;
  for (const r of results) {
    run = r.ok ? run + 1 : 0;
    bestStreak = Math.max(bestStreak, run);
  }
  return {
    points: results.reduce((a, r) => a + r.points, 0),
    correct: good.length,
    total: results.length,
    bestStreak,
    averageMs: good.length ? good.reduce((a, r) => a + r.elapsedMs, 0) / good.length : null,
  };
}

export function artistPool(tracks: Track[], clipMs: number): Track[] {
  const artists = new Set<string>();
  return tracks.filter(t => {
    const id = t.artist.trim().toLowerCase();
    if (!id || !t.title.trim() || artists.has(id) || (t.durationMs > 0 && t.durationMs < clipMs + REVEAL_MS)) return false;
    artists.add(id);
    return true;
  });
}

export function matchesTitle(input: string, title: string) {
  const normalize = (s: string) => s.toLowerCase().normalize("NFD").replace(/[^\p{L}\p{N}]/gu, "");
  const key = normalize(title);
  if (!key) return input.trim() === title.trim();
  const answer = normalize(input);
  if (answer === key) return true;
  if (answer && answer === normalize(withoutParentheses(title))) return true;
  const bare = title.replace(/\[[^\]]*\]/g, " ");
  if (answer && answer === normalize(bare)) return true;
  const base = normalize(withoutParentheses(bare));
  return !!base && answer === base;
}

function withoutParentheses(bare: string) {
  for (let previous = ""; previous !== bare; ) {
    previous = bare;
    bare = bare.replace(/[(][^()]*[)]/g, " ");
  }
  return bare;
}

export const duration = (seconds: number, index: number, faster: boolean) =>
  (faster ? Math.max(3, seconds - index * 2) : seconds) * 1000;

export function albums(tracks: Track[]) {
  const covers = new Set<string>();
  const names = new Set<string>();
  return tracks.filter(t => {
    const name = t.album?.trim().toLowerCase();
    if (!name || !t.cover?.trim() || covers.has(t.cover) || names.has(name)) return false;
    covers.add(t.cover);
    names.add(name);
    return true;
  });
}

export function pixelRounds(tracks: Track[], count: number): Round[] {
  const all = albums(tracks);
  if (all.length < MIN_TRACKS) return [];
  return shuffle(all, Math.random).slice(0, count).map(track => {
    const others = shuffle(all.filter(t => t !== track), Math.random).slice(0, CHOICES - 1);
    const options = shuffle([...others, track], Math.random);
    return { track, choices: options.map(t => t.album.trim()), correct: options.indexOf(track), offsetMs: 0 };
  });
}
