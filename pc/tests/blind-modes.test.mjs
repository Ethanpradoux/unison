import { test } from "node:test";
import assert from "node:assert/strict";
import { artistRounds, duration, matchesTitle } from "../src/lib/blind.ts";

test("artist questions keep four distinct choices and the original track", () => {
  const songs = ["A", " a ", "B", "C", "", "D"].map((artist, i) =>
    ({ artist, title: String(i), durationMs: 180000 }));
  const rounds = artistRounds(songs, 10, 20000, () => 0);
  assert.equal(rounds.length, 4);
  for (const r of rounds) {
    assert.equal(new Set(r.choices).size, 4);
    assert.equal(r.choices[r.correct], r.track.artist.trim());
    assert.ok(songs.includes(r.track));
  }
  assert.deepEqual(artistRounds(songs.slice(0, 5), 10, 20000), []);
});

test("expert mode tolerates accents and punctuation without partial matches", () => {
  assert.ok(matchesTitle("l ETE", "L’été !"));
  assert.ok(!matchesTitle("été", "L’été !"));
  assert.ok(!matchesTitle("?", "!"));
});

test("progressive clips reach a three second floor", () => {
  assert.equal(duration(10, 2, true), 6000);
  assert.equal(duration(20, 30, true), 3000);
  assert.equal(duration(20, 30, false), 20000);
});

test("parentheses are optional in expert mode", () => {
  const title = "Pray for Plagues (2026 Repented)";
  assert.ok(matchesTitle("Pray for Plagues", title));
  assert.ok(matchesTitle(title, title));
  assert.ok(matchesTitle("lete", "L’été (Live) (2026)"));
  assert.ok(!matchesTitle("Pray", title));
  assert.ok(!matchesTitle("!!!", "(Intro)"));
  assert.ok(matchesTitle("Song", "Song (Live (2026 Remaster))"));
});

test("expert accepts titles without square brackets, with or without parentheses", () => {
  const title = "State Of Grace (Acoustic Version) [Taylor’s Version]";
  assert.ok(matchesTitle(title, title));
  assert.ok(matchesTitle("State Of Grace (Acoustic Version)", title));
  assert.ok(matchesTitle("State Of Grace", title));
  assert.ok(matchesTitle("Song", "Song [Live] [2026]"));
  assert.ok(!matchesTitle("State", title));
  assert.ok(!matchesTitle("", "[Intro]"));
});

test("parentheses can be omitted while keeping brackets", () => {
  assert.equal(matchesTitle("Halo [HD]", "Halo (Live) [HD]"), true);
});

test("pixel requires distinct album names and covers and keeps the right answer", async () => {
  const { pixelRounds } = await import("../src/lib/blind.ts");
  const tracks = ["A", "B", "C", "D"].map(album => ({ album, cover: album }));
  const partial = [...tracks.slice(0, 3), { album: " a ", cover: "X" }, { album: "E", cover: "B" }, { album: "F", cover: "" }];
  assert.deepEqual(pixelRounds(partial, 5), []);
  const questions = pixelRounds(tracks, 5);
  assert.equal(questions.length, 4);
  for (const q of questions) {
    assert.equal(new Set(q.choices).size, 4);
    assert.equal(q.choices[q.correct], q.track.album);
  }
});
