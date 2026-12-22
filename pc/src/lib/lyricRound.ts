import type { Round } from "./blind";
import type { Lyrics } from "./types";

export function lyricRound(round: Round, lyrics: Lyrics | null, clipMs: number, random = Math.random): Round | null {
  const lines = lyrics?.lines.flatMap(({ text, timeMs }) => {
    const words = text.match(/[\p{L}\p{M}]+(?:['’\-][\p{L}\p{M}]+)*/gu) ?? [];
    const answer = words.at(-1);
    if (!answer || words.length < 4 || answer.length < 2 || text.length > 110) return [];
    const offsetMs = Math.max(0, timeMs - 1500);
    if (round.track.durationMs && offsetMs + clipMs + 7000 > round.track.durationMs) return [];
    return [{ answer, offsetMs, prompt: text.slice(0, text.lastIndexOf(answer)) + "____" }];
  }) ?? [];
  const unique = [...new Map(lines.map(l => [l.answer.toLowerCase(), l])).values()];
  if (unique.length < 4) return null;
  const draw = () => unique.splice(Math.floor(random() * unique.length), 1)[0];
  const { answer, prompt, offsetMs } = draw();
  const choices = [draw().answer, draw().answer, draw().answer];
  const correct = Math.floor(random() * 4);
  choices.splice(correct, 0, answer);
  return { track: round.track, prompt, choices, correct, offsetMs };
}
