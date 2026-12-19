// node sync-server/test/tago.test.mjs
import assert from "node:assert/strict";
import { proxy, tagoRoute, _reset } from "../src/tago.js";

let calls = [];
globalThis.fetch = async (u) => {
  calls.push(u);
  await new Promise((r) => setTimeout(r, 20));
  return new Response(JSON.stringify({ response: { header: { resultCode: "00" }, body: { n: calls.length } } }));
};
const env = { TAGO_KEY: "a/b+c" };
const u = (q) => new URL("https://x.dev/tago/ArvlInfoInqireService/getSttnAcctoArvlPrearngeInfoList?" + q);

// 허용 목록 밖은 404
assert.equal(tagoRoute("/tago/Foo/bar"), null);
assert.equal((await proxy(env, new URL("https://x.dev/tago/Foo/bar"))).status, 404);

// 같은 요청이 동시에 오면 TAGO 는 한 번 · 인자 순서와 앱이 붙인 serviceKey 는 무시
const [a, b] = await Promise.all([proxy(env, u("cityCode=32010&nodeId=N1")), proxy(env, u("nodeId=N1&cityCode=32010&serviceKey=zzz"))]);
assert.equal(calls.length, 1);
assert.equal(await a.text(), await b.text());
assert.ok(calls[0].includes("serviceKey=a%2Fb%2Bc"));
assert.ok(!calls[0].includes("zzz"));

// 10초 안에는 기억한 값
const c = await proxy(env, u("cityCode=32010&nodeId=N1"), Date.now() + 5_000);
assert.equal(c.headers.get("X-Cache"), "HIT");
assert.equal(calls.length, 1);
// 10초 지나면 다시
await proxy(env, u("cityCode=32010&nodeId=N1"), Date.now() + 11_000);
assert.equal(calls.length, 2);

// 오류 응답(세션 초과)은 기억하지 않는다
_reset(); calls = [];
globalThis.fetch = async (u) => { calls.push(u); return new Response('{"response":{"header":{"resultCode":"99","resultMsg":"최대 세션을 초과했습니다(30/30)"}}}'); };
await proxy(env, u("nodeId=N2"));
await proxy(env, u("nodeId=N2"));
assert.equal(calls.length, 2);
console.log("ok");
