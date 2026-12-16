import type { Snapshot, Track } from "./types";

export function blend(s: Snapshot) {
  if (s.members.length < 2 || s.anchor.item?.track.id.startsWith("blind:")) return null;
  const ids = new Set(s.members.map(m => m.id));
  const groups = new Map<string, Map<string, Track>>();
  for (const item of [s.anchor.item, ...s.queue]) {
    if (!item || !ids.has(item.addedBy) || item.addedBy === "auto" || item.track.id.startsWith("local:")) continue;
    const songs = groups.get(item.addedBy) ?? new Map<string, Track>();
    if (!songs.has(item.track.id)) songs.set(item.track.id, item.track);
    groups.set(item.addedBy, songs);
  }
  if (groups.size < 2) return null;
  const lists = Array.from(groups.values(), g => [...g.values()]);
  const artists = new Map<string, string>();
  const shared = new Set<string>();
  const common = new Map<string, string>();
  const seen = new Set<string>();
  for (const songs of lists) {
    const own = new Set<string>();
    for (const t of songs) {
      if (seen.has(t.id)) common.set(t.id, t.title);
      seen.add(t.id);
      const key = t.artist.trim().toLowerCase();
      if (!key || own.has(key)) continue;
      own.add(key);
      if (artists.has(key)) shared.add(artists.get(key)!);
      else artists.set(key, t.artist.trim());
    }
  }
  const slots = Math.min(10, ...lists.map(l => l.length));
  const mix = new Map<string, Track>();
  for (let i = 0; i < slots; i++) for (const songs of lists) mix.set(songs[i].id, songs[i]);
  return { tracks: [...mix.values()], artists: [...shared], common: [...common.values()],
    percent: artists.size ? Math.floor(100 * shared.size / artists.size) : null };
}
