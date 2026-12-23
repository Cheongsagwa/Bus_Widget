/**
 * 과거 도착 기록 — 즐겨찾기한 춘천 노선의 버스가 정류장마다 몇 시에 왔는지 모은다.
 *
 * 1분마다(예약 작업) 노선별 버스 위치(TAGO)를 한 번씩 받아, 차량의 정류장 순번이 바뀌면
 * 그 사이 정류장들의 도착 시각을 기록한다. 1분 사이 여러 정류장을 지나면 시간을 고르게 나눈다.
 * 노선 하나를 한 번 부르면 그 노선의 모든 정류장이 한꺼번에 기록된다.
 *
 * 저장소: D1 (KV 는 무료 쓰기가 하루 1,000건이라 부족)
 *   watch(user, route)            — 누가 어떤 노선을 즐겨찾기했는지 (/favorites 를 부를 때 갱신)
 *   route_stops(route, json, at)  — 노선 정류장 순번 → 정류장 id (하루 한 번 새로 받음)
 *   positions(route, json, at)    — 직전 1분의 차량 위치
 *   arrival(route, node, day, minute, vehicle) — 기록 (8일 지나면 지움)
 */

const TAGO = "https://apis.data.go.kr/1613000";
const CITY = "32010"; // 춘천 — 'CCB' 로 시작하는 노선만 모은다
const KEEP_DAYS = 8;
/** 1분 사이 이보다 많이 건너뛰면 (GPS 튐 · 다른 회차) 사이를 채우지 않는다 */
const MAX_JUMP = 15;
const STOPS_TTL_MS = 24 * 3600 * 1000;

// 표 정의는 schema.sql

// ------------------------------------------------------------------ 시간 (한국 시각)

const KST_MS = 9 * 3600 * 1000;

/** 한국 날짜 "2026-11-06" 와 그날 0시부터 지난 분 */
export function kst(ms) {
  const d = new Date(ms + KST_MS);
  return {
    day: d.toISOString().slice(0, 10),
    minute: d.getUTCHours() * 60 + d.getUTCMinutes(),
  };
}

/** 오늘(한국)에서 n일 전 날짜 */
export function dayBefore(ms, n) {
  return kst(ms - n * 24 * 3600 * 1000).day;
}

// ------------------------------------------------------------------ 즐겨찾기 → watch

/** 즐겨찾기 노선 줄("routeId|routeNo|type")에서 춘천 노선 id 만 */
export function watchedRoutes(routes) {
  return [...new Set(
    (routes || []).map((r) => String(r).split("|")[0]).filter((id) => /^CCB[0-9]{1,20}$/.test(id))
  )];
}

/** 이 사용자의 즐겨찾기 노선을 기록 대상으로 맞춘다 (바뀐 게 없으면 쓰지 않는다) */
export async function syncWatch(db, user, routes) {
  if (!db) return;
  const wanted = watchedRoutes(routes);
  const { results } = await db.prepare("SELECT route FROM watch WHERE user = ?").bind(user).all();
  const have = new Set(results.map((r) => r.route));
  if (have.size === wanted.length && wanted.every((r) => have.has(r))) return;
  const stmts = [db.prepare("DELETE FROM watch WHERE user = ?").bind(user)];
  wanted.forEach((r) => stmts.push(db.prepare("INSERT INTO watch (user, route) VALUES (?, ?)").bind(user, r)));
  await db.batch(stmts);
}

export async function clearWatch(db, user) {
  if (db) await db.prepare("DELETE FROM watch WHERE user = ?").bind(user).run();
}

// ------------------------------------------------------------------ 도착 판정 (순수 함수)

/**
 * 직전 위치와 지금 위치로 이번 1분 동안의 도착을 만든다.
 * prev, now: { vehicle: { ord, at } } / stopAt(ord) → 정류장 id
 * 반환: { arrivals: [{ vehicle, node, at }], state: 다음 판정에 쓸 위치 }
 */
export function detectArrivals(prev, now, stopAt) {
  const out = [];
  const state = {};
  for (const [vehicle, cur] of Object.entries(now)) {
    const before = prev[vehicle];
    state[vehicle] = cur;
    const push = (ord, at) => {
      const node = stopAt(ord);
      if (node) out.push({ vehicle, node, at });
    };
    // 순번이 한두 칸 뒤로 가는 건 GPS 흔들림 — 무시하고 앞 위치를 그대로 기억한다
    if (before && cur.ord < before.ord && before.ord - cur.ord <= 2) {
      state[vehicle] = before;
      continue;
    }
    if (!before || cur.ord < before.ord || cur.ord - before.ord > MAX_JUMP) {
      // 처음 보이는 차 · 새 회차 · 순번이 튐 → 지금 정류장만
      if (!before || cur.ord !== before.ord) push(cur.ord, cur.at);
      continue;
    }
    const steps = cur.ord - before.ord;
    // 지난 정류장들은 직전 확인 시각 ~ 지금 사이에 고르게 나눈다
    for (let k = 1; k <= steps; k++) {
      push(before.ord + k, Math.round(before.at + ((cur.at - before.at) * k) / steps));
    }
  }
  return { arrivals: out, state };
}

// ------------------------------------------------------------------ TAGO

function url(endpoint, key, params) {
  // 포털 키는 이미 인코딩된 것(%포함)과 아닌 것 두 가지 — 앱(TagoApi.urlBuilder)과 같은 규칙
  const k = key.includes("%") ? key : encodeURIComponent(key);
  const q = Object.entries({ ...params, _type: "json" })
    .map(([a, b]) => `${a}=${encodeURIComponent(b)}`).join("&");
  return `${endpoint}?serviceKey=${k}&${q}`;
}

async function items(u) {
  const res = await fetch(u, { headers: { Accept: "application/json" } });
  if (!res.ok) throw new Error("HTTP " + res.status);
  const body = await res.json();
  // 연결이 꽉 차면(코드 99) 200 으로 오류가 온다 — '버스 없음'으로 보면 직전 위치가 지워져 기록이 끊긴다
  const code = body && body.response && body.response.header && body.response.header.resultCode;
  if (code !== "00" && code !== "0") throw new Error("TAGO " + code);
  const it = body && body.response && body.response.body && body.response.body.items;
  const item = it && it.item;
  if (!item) return [];
  return Array.isArray(item) ? item : [item];
}

async function busPositions(key, route) {
  const list = await items(url(`${TAGO}/BusLcInfoInqireService/getRouteAcctoBusLcList`, key,
    { cityCode: CITY, routeId: route, numOfRows: "100", pageNo: "1" }));
  const out = {};
  for (const o of list) {
    const vehicle = String(o.vehicleno || "");
    const ord = Number(o.nodeord);
    if (vehicle && Number.isFinite(ord) && ord > 0) out[vehicle] = { ord };
  }
  return out;
}

async function routeStops(db, key, route, nowMs) {
  const row = await db.prepare("SELECT json, at FROM route_stops WHERE route = ?").bind(route).first();
  if (row && nowMs - row.at < STOPS_TTL_MS) return JSON.parse(row.json);
  const list = await items(url(`${TAGO}/BusRouteInfoInqireService/getRouteAcctoThrghSttnList`, key,
    { cityCode: CITY, routeId: route, numOfRows: "500", pageNo: "1" }));
  const byOrd = {};
  for (const o of list) {
    const ord = Number(o.nodeord);
    if (o.nodeid && Number.isFinite(ord)) byOrd[ord] = String(o.nodeid);
  }
  if (Object.keys(byOrd).length === 0) {
    if (row) return JSON.parse(row.json); // 받기 실패 → 어제 것이라도
    throw new Error("no stops");
  }
  await db.prepare("INSERT OR REPLACE INTO route_stops (route, json, at) VALUES (?, ?, ?)")
    .bind(route, JSON.stringify(byOrd), nowMs).run();
  return byOrd;
}

// ------------------------------------------------------------------ 예약 작업

export async function collect(env, nowMs = Date.now()) {
  const db = env.HISTORY;
  const key = env.TAGO_KEY;
  if (!db || !key) return;
  const { minute } = kst(nowMs);
  // 새벽 1시 ~ 5시는 버스가 없다 — 부르지 않는다 (4시에 오래된 기록만 지움)
  if (minute >= 60 && minute < 300) {
    if (minute === 240) {
      await db.prepare("DELETE FROM arrival WHERE day < ?").bind(dayBefore(nowMs, KEEP_DAYS)).run();
    }
    return;
  }
  const { results } = await db.prepare("SELECT DISTINCT route FROM watch").all();
  // 노선을 하나씩 — TAGO 서버의 연결(30개)이 자주 꽉 차므로 한꺼번에 부르지 않는다
  for (const r of results) {
    await collectRoute(db, key, r.route, nowMs).catch(() => {});
  }
}

async function collectRoute(db, key, route, nowMs) {
  const [stops, positions, prevRow] = await Promise.all([
    routeStops(db, key, route, nowMs),
    busPositions(key, route),
    db.prepare("SELECT json, at FROM positions WHERE route = ?").bind(route).first(),
  ]);
  const now = {};
  for (const [v, p] of Object.entries(positions)) now[v] = { ord: p.ord, at: nowMs };
  // 직전 기록이 10분 넘게 묵었으면 (작업이 쉬었음) 이어 붙이지 않는다
  const prev = prevRow && nowMs - prevRow.at < 10 * 60 * 1000 ? JSON.parse(prevRow.json) : {};
  const { arrivals, state } = detectArrivals(prev, now, (ord) => stops[ord]);

  const stmts = [db.prepare("INSERT OR REPLACE INTO positions (route, json, at) VALUES (?, ?, ?)")
    .bind(route, JSON.stringify(state), nowMs)];
  for (const a of arrivals) {
    const t = kst(a.at);
    stmts.push(db.prepare(
      "INSERT OR IGNORE INTO arrival (route, node, day, minute, vehicle) VALUES (?, ?, ?, ?, ?)"
    ).bind(route, a.node, t.day, t.minute, a.vehicle));
  }
  await db.batch(stmts);
}

// ------------------------------------------------------------------ 조회

/**
 * GET /history?route=CCB…&node=CCB…
 * → { days: [{ day: "2026-11-05", ago: 1, times: ["07:42", …] }, … 3일 전까지] }
 */
export async function history(env, params, nowMs = Date.now()) {
  const route = params.get("route") || "";
  const node = params.get("node") || "";
  if (!/^[A-Z0-9]{3,30}$/.test(route) || !/^[A-Z0-9]{3,30}$/.test(node)) {
    return { status: 400, body: { error: "bad_params" } };
  }
  if (!env.HISTORY) return { status: 200, body: { days: [] } };
  const wanted = [1, 2, 3].map((ago) => ({ ago, day: dayBefore(nowMs, ago) }));
  const { results } = await env.HISTORY.prepare(
    "SELECT day, minute FROM arrival WHERE route = ? AND node = ? AND day IN (?, ?, ?) ORDER BY minute"
  ).bind(route, node, ...wanted.map((w) => w.day)).all();
  const days = wanted.map(({ ago, day }) => ({
    day,
    ago,
    times: results.filter((r) => r.day === day).map((r) => hhmm(r.minute)),
  }));
  return { status: 200, body: { days } };
}

function hhmm(minute) {
  const h = String(Math.floor(minute / 60)).padStart(2, "0");
  const m = String(minute % 60).padStart(2, "0");
  return `${h}:${m}`;
}
