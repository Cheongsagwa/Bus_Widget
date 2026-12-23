/**
 * TAGO(공공데이터포털 버스 API) 중계 — 앱 대신 서버가 TAGO 를 부른다.
 *
 *   GET /tago/<서비스>/<오퍼레이션>?<TAGO 와 같은 인자, serviceKey 빼고>
 *
 * 왜: TAGO 서버는 연결 30개가 차면 '가용한 세션이 존재하지 않습니다. (30/30)' 을 준다. 우리 키만의 한도가 아니라서
 * 중계로 없앨 수는 없다 (막히면 앱이 시청 BIS 로 대신한다). 여기서는 우리 요청을 줄인다.
 *  - 같은 요청이 동시에 오면 TAGO 에는 한 번만 묻고 결과를 나눈다
 *  - 잠깐(실시간 10초 · 그 외 1시간) 기억해 두고 같은 요청엔 바로 답한다
 *  - 이 서버에서 TAGO 로 동시에 나가는 요청 수를 묶는다
 * 기억: Worker 메모리(같은 인스턴스) + Cloudflare 캐시(같은 데이터센터, 인스턴스끼리 공유). KV 는 무료 쓰기가 하루 1,000건이라 안 쓴다.
 * 앱은 이 서버에 닿지 못하면 TAGO 를 직접 부른다 (TagoApi.get).
 */

const TAGO = "https://apis.data.go.kr/1613000";

/** 서비스 → 허용 오퍼레이션 → 기억해 두는 시간(ms) */
const ALLOWED = {
  BusSttnInfoInqireService: {
    getSttnNoList: 3600_000,
    getCrdntPrxmtSttnList: 3600_000,
    getSttnThrghRouteList: 3600_000,
  },
  ArvlInfoInqireService: {
    getSttnAcctoArvlPrearngeInfoList: 10_000,
    getSttnAcctoSpcifyRouteBusArvlPrearngeInfoList: 10_000,
  },
  BusRouteInfoInqireService: {
    getRouteNoList: 3600_000,
    getRouteAcctoThrghSttnList: 3600_000,
    getRouteInfoIem: 3600_000,
  },
  BusLcInfoInqireService: {
    getRouteAcctoBusLcList: 10_000,
    getRouteAcctoSpcifySttnAccesBusLcInfo: 10_000,
  },
};

const MAX_PARALLEL = 6;
const MAX_ENTRIES = 2000;

/** key → { at, ttl, status, body } */
const memo = new Map();
/** key → Promise<{status, body}> (같은 요청이 진행 중) */
const inflight = new Map();
let running = 0;
const waiting = [];

async function gate(fn) {
  if (running >= MAX_PARALLEL) await new Promise((r) => waiting.push(r));
  running++;
  try {
    return await fn();
  } finally {
    running--;
    const next = waiting.shift();
    if (next) next();
  }
}

/** 앱(TagoApi.urlBuilder)과 같은 규칙: 이미 인코딩된 키(%포함)는 그대로 */
function keyParam(key) {
  return key.includes("%") ? key : encodeURIComponent(key);
}

export function tagoRoute(pathname) {
  const m = /^\/tago\/([A-Za-z]+)\/([A-Za-z]+)$/.exec(pathname);
  if (!m) return null;
  const ttl = ALLOWED[m[1]] && ALLOWED[m[1]][m[2]];
  return ttl ? { service: m[1], op: m[2], ttl } : null;
}

export async function proxy(env, url, nowMs = Date.now()) {
  const route = tagoRoute(url.pathname);
  if (!route) return new Response('{"error":"not_found"}', { status: 404, headers: JSON_HEADERS });
  if (!env.TAGO_KEY) return new Response('{"error":"no_key"}', { status: 503, headers: JSON_HEADERS });

  const params = new URLSearchParams(url.searchParams);
  params.delete("serviceKey");
  params.sort();
  const key = `${route.service}/${route.op}?${params}`;

  const hit = memo.get(key);
  if (hit && nowMs - hit.at < hit.ttl) return reply(hit, "HIT");

  // 인스턴스가 여러 개라 메모리만으로는 잘 안 맞는다 → 데이터센터 캐시 (키 없는 주소가 열쇠)
  const edge = typeof caches !== "undefined" ? caches.default : null;
  const cacheKey = new Request(`https://tago-cache.internal/${key}`);
  if (edge) {
    const cached = await edge.match(cacheKey).catch(() => null);
    if (cached) {
      const body = await cached.text();
      memo.set(key, { at: nowMs, ttl: route.ttl, status: 200, body });
      return reply({ status: 200, body }, "EDGE");
    }
  }

  let job = inflight.get(key);
  if (!job) {
    job = gate(async () => {
      const res = await fetch(
        `${TAGO}/${route.service}/${route.op}?serviceKey=${keyParam(env.TAGO_KEY)}&${params}`,
        { headers: { Accept: "application/json" } },
      );
      return { status: res.status, body: await res.text() };
    }).finally(() => inflight.delete(key));
    inflight.set(key, job);
  }
  const r = await job;
  // 정상 응답만 기억한다 — 한도 · 세션 초과 같은 오류는 다음 요청이 다시 묻게
  if (r.status === 200 && !isTagoError(r.body)) {
    if (memo.size >= MAX_ENTRIES) memo.delete(memo.keys().next().value);
    memo.set(key, { at: nowMs, ttl: route.ttl, status: r.status, body: r.body });
    if (edge) {
      const res = new Response(r.body, { headers: { "Cache-Control": `max-age=${Math.round(route.ttl / 1000)}` } });
      await edge.put(cacheKey, res).catch(() => {});
    }
  }
  return reply(r, "MISS");
}

function isTagoError(body) {
  const t = body.trimStart();
  if (t.startsWith("<")) return true;
  const m = /"resultCode"\s*:\s*"([^"]*)"/.exec(t);
  return !!m && m[1] !== "00" && m[1] !== "0";
}

function reply(r, cache) {
  const type = r.body.trimStart().startsWith("<") ? "application/xml; charset=utf-8" : JSON_HEADERS["Content-Type"];
  return new Response(r.body, { status: r.status, headers: { "Content-Type": type, "X-Cache": cache } });
}

/** 테스트용 */
export function _reset() {
  memo.clear();
  inflight.clear();
}

const JSON_HEADERS = { "Content-Type": "application/json; charset=utf-8" };
