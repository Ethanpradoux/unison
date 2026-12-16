import { test } from "node:test";
import assert from "node:assert/strict";
import { pool, rounds } from "../src/lib/blind.ts";

test("filter before keeping the first playable copy", () => {
  const song = { title: "Song", artist: "A", durationMs: 27000 };
  const unknown = { ...song, title: "Unknown", durationMs: 0 };
  const tracks = [{ ...song, durationMs: 26999 }, song, { ...song, title: " SONG " }, unknown];
  assert.deepEqual(pool(tracks, 20000), [song, unknown]);
  assert.deepEqual(rounds(tracks, 5, 20000), []);
});
