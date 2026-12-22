import type { Track } from "./types";

const normalize = (s: string) => s.normalize("NFD").replace(/\p{M}/gu, "").toLowerCase()
  .replace(/œ/g, "oe").replace(/æ/g, "ae").replace(/[‘’ʼ]/g, "'");

// Keep the original positions so playback and removal target the right occurrence.
export function matchingIndices(tracks: Track[], query: string): number[] {
  if (!query.trim()) return tracks.map((_, i) => i);
  const terms = normalize(query).trim().split(/\s+/);
  return tracks.flatMap((t, i) => {
    const text = normalize([t.title, t.artist, t.album].join(" "));
    return terms.every(term => text.includes(term)) ? [i] : [];
  });
}
