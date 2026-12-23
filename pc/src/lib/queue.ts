import type { Snapshot } from "./types";

/** Vrai si un titre touché rejoint la file au lieu de la remplacer : on est à plusieurs et quelque chose est lancé. */
export function joinsQueue(s: Pick<Snapshot, "members" | "anchor">): boolean {
  return s.members.length > 1 && s.anchor.item !== null;
}
