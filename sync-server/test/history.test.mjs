// node sync-server/test/history.test.mjs
import assert from "node:assert/strict";
import { detectArrivals, kst, dayBefore, watchedRoutes } from "../src/history.js";

const stopAt = (ord) => (ord >= 1 && ord <= 40 ? "N" + ord : undefined);
const T = 1_000_000;

// 처음 보이는 차 → 지금 정류장만
let r = detectArrivals({}, { A: { ord: 5, at: T } }, stopAt);
assert.deepEqual(r.arrivals, [{ vehicle: "A", node: "N5", at: T }]);

// 1분 사이 3정류장 → 시간을 고르게 나눔
r = detectArrivals({ A: { ord: 5, at: T } }, { A: { ord: 8, at: T + 60_000 } }, stopAt);
assert.deepEqual(r.arrivals.map((a) => [a.node, a.at]), [["N6", T + 20_000], ["N7", T + 40_000], ["N8", T + 60_000]]);

// 서 있음 → 기록 없음, 시각은 최신으로
r = detectArrivals({ A: { ord: 5, at: T } }, { A: { ord: 5, at: T + 60_000 } }, stopAt);
assert.equal(r.arrivals.length, 0);
assert.equal(r.state.A.at, T + 60_000);

// 한 칸 뒤로 (GPS 흔들림) → 무시, 앞 위치 유지
r = detectArrivals({ A: { ord: 9, at: T } }, { A: { ord: 8, at: T + 60_000 } }, stopAt);
assert.equal(r.arrivals.length, 0);
assert.deepEqual(r.state.A, { ord: 9, at: T });

// 새 회차 (크게 뒤로) → 지금 정류장만
r = detectArrivals({ A: { ord: 38, at: T } }, { A: { ord: 1, at: T + 60_000 } }, stopAt);
assert.deepEqual(r.arrivals.map((a) => a.node), ["N1"]);

// 너무 많이 건너뜀 → 지금 정류장만
r = detectArrivals({ A: { ord: 1, at: T } }, { A: { ord: 30, at: T + 60_000 } }, stopAt);
assert.deepEqual(r.arrivals.map((a) => a.node), ["N30"]);

// 한국 시각: UTC 2026-11-05 22:30 = KST 11-06 07:30
const ms = Date.UTC(2026, 10, 5, 22, 30);
assert.deepEqual(kst(ms), { day: "2026-11-06", minute: 450 });
assert.equal(dayBefore(ms, 1), "2026-11-05");

assert.deepEqual(watchedRoutes(["CCB250000200|2|지선", "GGB1|1|", "CCB250000200|2|x", "bad"]), ["CCB250000200"]);
console.log("ok");
