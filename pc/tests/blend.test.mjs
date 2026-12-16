import { test } from "node:test";
import assert from "node:assert/strict";
import { blend } from "../src/lib/blend.ts";

test("equal slots, shared choices, no auto or local tracks", () => {
  const song = (addedBy, id, artist) => ({ addedBy, track: { id, title: id, artist } });
  const s = { members: [{id:"a"}, {id:"b"}], anchor:{item: song("a","1","X")},
    queue:[song("auto","radio","Y"),song("a","2","Y"),song("a","3","Y")] };
  assert.equal(blend(s), null);
  s.queue.push(song("b","local:file","X"), song("b","4"," x "), song("b","2","Y"));
  const mix = blend(s);
  assert.deepEqual(mix.tracks.map(t => t.id), ["1","4","2"]);
  assert.deepEqual(mix.common, ["2"]);
  assert.equal(mix.percent, 100);
});
