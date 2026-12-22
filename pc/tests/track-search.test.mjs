import { test } from "node:test";
import assert from "node:assert/strict";
import { matchingIndices } from "../src/lib/trackSearch.ts";

test("search across fields preserves playlist positions and duplicates", () => {
  const song = { title: "L’été", artist: "Alice", album: "À Paris" };
  const tracks = [{ ...song, artist: "Bob" }, song, song];
  assert.deepEqual(matchingIndices(tracks, " paris  ETE alice "), [1, 2]);
  assert.deepEqual(matchingIndices(tracks, "bob"), [0]);
  assert.deepEqual(matchingIndices(tracks, "inconnu"), []);
  assert.deepEqual(matchingIndices(tracks, " "), [0, 1, 2]);
});

test("French ligatures and typographic apostrophes", () => {
  assert.deepEqual(matchingIndices([{title: "Cœur d’or"}], "coeur d'or"), [0]);
});
