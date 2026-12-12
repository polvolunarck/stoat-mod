// Testes locais do relay: sem conta Cloudflare, storage e FCM mockados.
// Rodar: node --test test/
import { test } from "node:test";
import assert from "node:assert/strict";
import { handleRequest } from "../src/index.js";

function mockKv(clock) {
  const map = new Map();
  const alive = (e) => !e.expiresAt || clock.now < e.expiresAt;
  return {
    map,
    async get(key) {
      const e = map.get(key);
      if (!e || !alive(e)) { map.delete(key); return null; }
      return e.value;
    },
    async put(key, value, opts = {}) {
      map.set(key, {
        value,
        expiresAt: opts.expirationTtl ? clock.now + opts.expirationTtl * 1000 : null,
      });
    },
    async delete(key) { map.delete(key); },
    async list({ prefix }) {
      return {
        keys: [...map.entries()]
          .filter(([k, e]) => k.startsWith(prefix) && alive(e))
          .map(([name]) => ({ name })),
      };
    },
  };
}

function setup({ fcm = true } = {}) {
  const clock = { now: 1_700_000_000_000 };
  const wakes = [];
  const env = { RELAY_KV: mockKv(clock) };
  if (fcm) env.__fcmSend = async (w) => { wakes.push(w); return { name: "mock" }; };
  const call = (path, opts = {}) =>
    handleRequest(new Request(`https://relay.example${path}`, opts), env, clock.now);
  return { clock, env, wakes, call };
}

async function register(call) {
  const res = await call("/v1/register", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ fcmToken: "fcm-token-de-teste-123456" }),
  });
  assert.equal(res.status, 201);
  return res.json();
}

test("health sem dados pessoais", async () => {
  const { call } = setup();
  const res = await call("/healthz");
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.equal(body.ok, true);
  assert.equal(body.fcm, "configured");
});

test("registro devolve endpoint único e segredos distintos", async () => {
  const { call } = setup();
  const a = await register(call);
  const b = await register(call);
  assert.notEqual(a.deviceId, b.deviceId);
  assert.match(a.endpoint, /\/v1\/push\//);
  assert.ok(!a.endpoint.includes(a.deviceSecret));
});

test("registro sem fcmToken é recusado", async () => {
  const { call } = setup();
  const res = await call("/v1/register", {
    method: "POST", headers: { "content-type": "application/json" }, body: "{}",
  });
  assert.equal(res.status, 400);
});

test("push guarda pacote fechado, acorda via FCM e app busca+ack", async () => {
  const { call, wakes } = setup();
  const dev = await register(call);
  const payload = new Uint8Array([1, 2, 3, 250, 251, 0, 99]);
  const pushRes = await call(new URL(dev.endpoint).pathname, {
    method: "POST",
    headers: {
      "content-encoding": "aes128gcm", ttl: "600", urgency: "high",
      authorization: "vapid t=segredo-do-servidor",
    },
    body: payload,
  });
  assert.equal(pushRes.status, 201);
  assert.equal((await pushRes.json()).wake, "sent");
  assert.equal(wakes.length, 1);
  assert.equal(wakes[0].fcmToken, "fcm-token-de-teste-123456");

  const listRes = await call(`/v1/packets/${dev.deviceId}`, {
    headers: { "x-device-secret": dev.deviceSecret },
  });
  assert.equal(listRes.status, 200);
  const { packets } = await listRes.json();
  assert.equal(packets.length, 1);
  assert.equal(packets[0].headers["content-encoding"], "aes128gcm");
  assert.equal(packets[0].headers.hasVapid, true);
  // corpo bruto idêntico (base64url) e sem vazar o Authorization
  const raw = Buffer.from(packets[0].body.replaceAll("-", "+").replaceAll("_", "/"), "base64");
  assert.deepEqual([...raw], [...payload]);
  assert.ok(!JSON.stringify(packets).includes("segredo-do-servidor"));

  const ackRes = await call(`/v1/packets/${dev.deviceId}/ack`, {
    method: "POST",
    headers: { "x-device-secret": dev.deviceSecret, "content-type": "application/json" },
    body: JSON.stringify({ packetIds: [packets[0].packetId] }),
  });
  assert.equal(ackRes.status, 200);
  const again = await (await call(`/v1/packets/${dev.deviceId}`, {
    headers: { "x-device-secret": dev.deviceSecret },
  })).json();
  assert.equal(again.packets.length, 0);
});

test("modo captura sem FCM: guarda, registra chegada, não acorda", async () => {
  const { call } = setup({ fcm: false });
  const dev = await register(call);
  assert.equal(dev.captureOnly, true);
  const pushRes = await call(new URL(dev.endpoint).pathname, {
    method: "POST",
    headers: { "content-encoding": "aes128gcm", ttl: "60" },
    body: new Uint8Array(146),
  });
  assert.equal((await pushRes.json()).wake, "capture");
  const status = await (await call(`/v1/status/${dev.deviceId}`, {
    headers: { "x-device-secret": dev.deviceSecret },
  })).json();
  assert.equal(status.captureOnly, true);
  assert.equal(status.pendingPackets, 1);
  assert.equal(status.arrivals.length, 1);
  assert.equal(status.arrivals[0].size, 146);
  assert.equal(status.arrivals[0].headers["content-encoding"], "aes128gcm");
});

test("endpoint errado e segredo errado são recusados", async () => {
  const { call } = setup();
  const dev = await register(call);
  const badPush = await call(`/v1/push/${dev.deviceId}/segredo-errado`, {
    method: "POST", body: new Uint8Array([1]),
  });
  assert.equal(badPush.status, 404);
  const badFetch = await call(`/v1/packets/${dev.deviceId}`, {
    headers: { "x-device-secret": "errado" },
  });
  assert.equal(badFetch.status, 401);
  const badStatus = await call(`/v1/status/${dev.deviceId}`);
  assert.equal(badStatus.status, 401);
});

test("TTL do pacote expira e some da busca", async () => {
  const { call, clock } = setup();
  const dev = await register(call);
  await call(new URL(dev.endpoint).pathname, {
    method: "POST", headers: { ttl: "60" }, body: new Uint8Array([7]),
  });
  clock.now += 61_000;
  const { packets } = await (await call(`/v1/packets/${dev.deviceId}`, {
    headers: { "x-device-secret": dev.deviceSecret },
  })).json();
  assert.equal(packets.length, 0);
});

test("corpo grande demais é recusado", async () => {
  const { call } = setup();
  const dev = await register(call);
  const res = await call(new URL(dev.endpoint).pathname, {
    method: "POST", body: new Uint8Array(17 * 1024),
  });
  assert.equal(res.status, 413);
});

test("unregister apaga aparelho e pacotes", async () => {
  const { call } = setup();
  const dev = await register(call);
  await call(new URL(dev.endpoint).pathname, {
    method: "POST", body: new Uint8Array([1]),
  });
  const res = await call(`/v1/register?deviceId=${dev.deviceId}`, {
    method: "DELETE", headers: { "x-device-secret": dev.deviceSecret },
  });
  assert.equal(res.status, 200);
  const after = await call(`/v1/packets/${dev.deviceId}`, {
    headers: { "x-device-secret": dev.deviceSecret },
  });
  assert.equal(after.status, 401);
});

test("rate limit de registro", async () => {
  const { call } = setup();
  let last;
  for (let i = 0; i < 12; i++) {
    last = await call("/v1/register", {
      method: "POST",
      headers: { "content-type": "application/json", "cf-connecting-ip": "1.2.3.4" },
      body: JSON.stringify({ fcmToken: "fcm-token-de-teste-123456" }),
    });
  }
  assert.equal(last.status, 429);
});

test("push aesgcm: headers Encryption/Crypto-Key preservados ponta a ponta, sem Authorization", async () => {
  const { call, wakes } = setup();
  const dev = await register(call);
  const encryption = 'salt="lngarbyKfMoi9Z75xYXmkg"';
  const cryptoKey = 'dh="BNoRDbb84JGm8g5Z5CFxurSqsXWJ11ItfXEWYVLE85Y7CYkDjXsIEc4aqxYaQ1G8BqkXCJ6DPpDrWtdWj_mugHU";p256ecdsa="chave-vapid-publica"';
  const pushRes = await call(new URL(dev.endpoint).pathname, {
    method: "POST",
    headers: {
      "content-encoding": "aesgcm", ttl: "2419200",
      encryption, "crypto-key": cryptoKey,
      authorization: "vapid t=jwt-secreto-do-servidor, k=chave",
    },
    body: new Uint8Array(1680),
  });
  assert.equal(pushRes.status, 201);
  assert.equal((await pushRes.json()).wake, "sent");
  assert.equal(wakes.length, 1);
  const { packets } = await (await call(`/v1/packets/${dev.deviceId}`, {
    headers: { "x-device-secret": dev.deviceSecret },
  })).json();
  assert.equal(packets.length, 1);
  assert.equal(packets[0].headers["content-encoding"], "aesgcm");
  assert.equal(packets[0].headers.encryption, encryption);
  assert.equal(packets[0].headers["crypto-key"], cryptoKey);
  assert.equal(packets[0].headers.hasVapid, true);
  assert.ok(!JSON.stringify(packets).includes("jwt-secreto-do-servidor"));
});

test("wake FCM sai antes do log de captura (latencia)", async () => {
  const { env, call } = setup();
  // IP proprio: o rate limit de register e compartilhado entre testes.
  const reg = await call("/v1/register", {
    method: "POST",
    headers: { "content-type": "application/json", "cf-connecting-ip": "203.0.113.99" },
    body: JSON.stringify({ fcmToken: "fcm-token-de-teste-123456" }),
  });
  assert.equal(reg.status, 201);
  const dev = await reg.json();
  const endpoint = new URL(dev.endpoint);
  let capExistedAtWake = null;
  env.__fcmSend = async () => {
    capExistedAtWake = [...env.RELAY_KV.map.keys()].some((k) => k.startsWith("cap:"));
    return { name: "mock" };
  };
  const res = await call(endpoint.pathname, {
    method: "POST",
    headers: { "content-encoding": "aesgcm" },
    body: new Uint8Array([1, 2, 3, 4]),
  });
  assert.equal(res.status, 201);
  assert.equal((await res.json()).wake, "sent");
  // No instante do wake o log de captura ainda nao tinha sido gravado;
  // depois da resposta ele existe (status continua funcionando).
  assert.equal(capExistedAtWake, false);
  assert.equal([...env.RELAY_KV.map.keys()].some((k) => k.startsWith("cap:")), true);
});
