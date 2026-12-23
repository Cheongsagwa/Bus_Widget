// node sync-server/test/worker.test.mjs — 가짜 D1(node:sqlite) + 가짜 TAGO 로 예약 작업 · /history 를 돌려 본다
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { readFileSync } from "node:fs";
import worker from "../src/index.js";
import { collect } from "../src/history.js";

const sql = new DatabaseSync(":memory:");
sql.exec(readFileSync(new URL("../schema.sql", import.meta.url), "utf8"));
function stmt(q, args = []) {
  return {
    bind: (...a) => stmt(q, a),
    all: async () => ({ results: sql.prepare(q).all(...args) }),
    first: async () => sql.prepare(q).get(...args) ?? null,
    run: async () => sql.prepare(q).run(...args),
  };
}
const HISTORY = { prepare: (q) => stmt(q), batch: async (list) => { for (const s of list) await s.run(); } };

let ord = 3;
globalThis.fetch = async (u) => {
  u = String(u);
  const body = (item) => new Response(JSON.stringify({ response: { header: { resultCode: "00" }, body: { items: { item } } } }));
  if (u.includes("getRouteAcctoThrghSttnList")) return body([1, 2, 3, 4, 5, 6].map((n) => ({ nodeid: "CCB" + n, nodeord: n })));
  if (u.includes("getRouteAcctoBusLcList")) return body({ vehicleno: "강원70자1234", nodeord: ord });
  throw new Error("unexpected " + u);
};
const env = { HISTORY, TAGO_KEY: "k" };
await HISTORY.prepare("INSERT INTO watch VALUES ('u1','CCB250000200')").run();

const d = (h, m) => Date.UTC(2026, 10, 4, h - 9, m); // 11-04 한국 h:m
await collect(env, d(7, 40));         // 처음 봄: CCB3 07:40
ord = 6; await collect(env, d(7, 41)); // 4,5,6 → 07:40:20, 07:40:40, 07:41
const now = Date.UTC(2026, 10, 5, 3, 0); // 11-05 한국 12:00 → 어제 = 11-04
const ctx = { waitUntil() {} };
const res = await worker.fetch(new Request("https://x/history?route=CCB250000200&node=CCB5"), { ...env }, ctx);
const j = await res.json();
// worker 는 지금 시각을 쓰므로 직접 조회 함수로 날짜 고정 확인
const { history } = await import("../src/history.js");
const h = await history(env, new URLSearchParams("route=CCB250000200&node=CCB5"), now);
assert.deepEqual(h.body.days[0], { day: "2026-11-04", ago: 1, times: ["07:40"] });
const h3 = await history(env, new URLSearchParams("route=CCB250000200&node=CCB3"), now);
assert.deepEqual(h3.body.days[0].times, ["07:40"]);
assert.equal(res.status, 200); assert.ok(Array.isArray(j.days));
const bad = await worker.fetch(new Request("https://x/history?route=../x&node=1"), env, ctx);
assert.equal(bad.status, 400);
// 새벽엔 부르지 않음
ord = 1; await collect(env, d(3, 0));
assert.equal(sql.prepare("SELECT COUNT(*) c FROM arrival").get().c, 4);
console.log("ok");
