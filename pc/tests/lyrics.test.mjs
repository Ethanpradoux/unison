import { test } from "node:test";
import assert from "node:assert/strict";
import { lyricRound } from "../src/lib/lyricRound.ts";

test("lyrics mask the last word, keep four distinct answers and align the clip", () => {
  const lines = ["été", "ÉTÉ", "automne", "hiver", "printemps"].map(w => ({text:"Voici la saison " + w, timeMs:5000}));
  const r = {track:{durationMs:60000}};
  assert.equal(lyricRound(r, null, 10000), null);
  assert.equal(lyricRound(r, {lines:lines.slice(0,4)}, 10000), null);
  const q = lyricRound(r, {lines}, 10000, () => 0);
  assert.equal(q.prompt, "Voici la saison ____");
  assert.equal(q.choices[q.correct], "ÉTÉ");
  assert.equal(new Set(q.choices).size,4);
  assert.equal(q.offsetMs,3500);
});
