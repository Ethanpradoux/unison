import { test } from "node:test";
import assert from "node:assert/strict";
import { joinsQueue } from "../src/lib/queue.ts";

test("a touched track joins the queue only when others are listening", () => {
  const item = { uid: "1", track: { id: "a" }, addedBy: "me" };
  const snap = (people, current) => ({ members: Array(people).fill({ id: "x" }), anchor: { item: current } });
  assert.equal(joinsQueue(snap(1, item)), false);
  assert.equal(joinsQueue(snap(2, item)), true);
  assert.equal(joinsQueue(snap(2, null)), false);
  assert.equal(joinsQueue(snap(0, null)), false);
});
