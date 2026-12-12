// stoat-mod push relay — relay cego de Web Push -> FCM.
//
// O Stoat manda Web Push criptografado para o endpoint único
// do aparelho; este Worker guarda o pacote FECHADO por pouco tempo e
// acorda o app via FCM só com um id. Quem descriptografa é o app, com a
// chave privada que nunca sai do aparelho (aesgcm do pushd oficial
// hoje, aes128gcm/RFC 8291 também aceito). O relay não conhece senha,
// sessão nem conteúdo de ninguém.
//
// Storage: Workers KV (binding RELAY_KV). Escolha: TTL nativo por chave
// (pacote expira sozinho), sem schema/migração, free tier suficiente
// para uso pessoal; consistência eventual é aceitável porque o app
// busca com retry e o pacote vive minutos. D1 daria consulta relacional
// que não precisamos e exigiria schema + limpeza manual de expirados.
//
// Secrets (wrangler secret put, nunca no código):
//   FCM_SERVICE_ACCOUNT  JSON da service account do Firebase (opcional:
//                        sem ele o relay roda em modo captura — guarda
//                        o pacote e registra a chegada, mas não acorda)
// Vars opcionais: CAPTURE_ONLY="1" força modo captura mesmo com FCM.

const MAX_BODY_BYTES = 16 * 1024; // push do Stoat é enxuto; teto anti-abuso
const MAX_PACKET_TTL_S = 3600;
const DEFAULT_PACKET_TTL_S = 3600;
const DEVICE_TTL_S = 180 * 24 * 3600;
const MAX_CAPTURE_LOG = 20;
// push: a origem é o pushd do Stoat (IP compartilhado por TODOS os
// usuários do relay), então o teto é alto; quem protege é o segredo
// no path do endpoint. register/fetch são por aparelho/IP do usuário.
const RATE = { windowMs: 60_000, register: 10, push: 1200, fetch: 120 };

const enc = new TextEncoder();
const dec = new TextDecoder();

function b64u(bytes) {
  let s = "";
  for (const b of bytes) s += String.fromCharCode(b);
  return btoa(s).replaceAll("+", "-").replaceAll("/", "_").replaceAll("=", "");
}
function b64uDecode(str) {
  const pad = str.length % 4 === 0 ? "" : "=".repeat(4 - (str.length % 4));
  const bin = atob(str.replaceAll("-", "+").replaceAll("_", "/") + pad);
  return Uint8Array.from(bin, (c) => c.charCodeAt(0));
}
function randomToken(bytes = 32) {
  return b64u(crypto.getRandomValues(new Uint8Array(bytes)));
}
async function sha256Hex(str) {
  const digest = await crypto.subtle.digest("SHA-256", enc.encode(str));
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}
function timingSafeEqual(a, b) {
  if (typeof a !== "string" || typeof b !== "string" || a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}
function json(status, obj) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: { "content-type": "application/json", "cache-control": "no-store" },
  });
}

// Rate limit best-effort em memória do isolate (não é fronteira de
// segurança; o segredo por aparelho é). Sem estado compartilhado.
const rateBuckets = new Map();
function rateLimited(kind, ip, now) {
  const key = `${kind}:${ip}`;
  const limit = RATE[kind] ?? 60;
  let bucket = rateBuckets.get(key);
  if (!bucket || now - bucket.start >= RATE.windowMs) {
    bucket = { start: now, count: 0 };
    rateBuckets.set(key, bucket);
    if (rateBuckets.size > 4096) rateBuckets.clear();
  }
  bucket.count += 1;
  return bucket.count > limit;
}

async function getDevice(env, deviceId) {
  if (!/^[A-Za-z0-9_-]{16,64}$/.test(deviceId)) return null;
  const raw = await env.RELAY_KV.get(`dev:${deviceId}`);
  return raw ? JSON.parse(raw) : null;
}
async function authDevice(env, request, deviceId) {
  const device = await getDevice(env, deviceId);
  if (!device) return null;
  const secret = request.headers.get("x-device-secret") ?? "";
  if (!timingSafeEqual(await sha256Hex(secret), device.secretHash)) return null;
  return device;
}

// --- FCM HTTP v1 (service account via secret; mockável em teste) ---
let fcmTokenCache = { token: null, expiresAt: 0 };
async function fcmAccessToken(env, now) {
  if (fcmTokenCache.token && now < fcmTokenCache.expiresAt - 60_000) {
    return fcmTokenCache.token;
  }
  const sa = JSON.parse(env.FCM_SERVICE_ACCOUNT);
  const iat = Math.floor(now / 1000);
  const header = b64u(enc.encode(JSON.stringify({ alg: "RS256", typ: "JWT" })));
  const claims = b64u(enc.encode(JSON.stringify({
    iss: sa.client_email,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token",
    iat,
    exp: iat + 3600,
  })));
  const pem = sa.private_key.replace(/-----[^-]+-----/g, "").replace(/\s/g, "");
  const key = await crypto.subtle.importKey(
    "pkcs8", b64uDecode(pem.replaceAll("+", "-").replaceAll("/", "_")),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"],
  );
  const sig = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5", key, enc.encode(`${header}.${claims}`),
  );
  const jwt = `${header}.${claims}.${b64u(new Uint8Array(sig))}`;
  const res = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion: jwt,
    }),
  });
  if (!res.ok) throw new Error(`fcm oauth ${res.status}`);
  const data = await res.json();
  fcmTokenCache = { token: data.access_token, expiresAt: now + data.expires_in * 1000 };
  return data.access_token;
}

async function sendFcmWake(env, fcmToken, packetId, now) {
  // Injeção de teste: env.__fcmSend substitui a rede (mock local).
  if (typeof env.__fcmSend === "function") {
    return env.__fcmSend({ fcmToken, packetId });
  }
  const sa = JSON.parse(env.FCM_SERVICE_ACCOUNT);
  const accessToken = await fcmAccessToken(env, now);
  const res = await fetch(
    `https://fcm.googleapis.com/v1/projects/${sa.project_id}/messages:send`,
    {
      method: "POST",
      headers: {
        authorization: `Bearer ${accessToken}`,
        "content-type": "application/json",
      },
      body: JSON.stringify({
        message: {
          token: fcmToken,
          data: { type: "mod.relay.wake", packetId },
          // Prioridade alta: acorda o aparelho na hora (sem debounce nosso).
          android: { priority: "HIGH", ttl: "3600s" },
        },
      }),
    },
  );
  if (!res.ok) throw new Error(`fcm send ${res.status}`);
  return res.json();
}

export async function handleRequest(request, env, now = Date.now(), ctx = null) {
  const url = new URL(request.url);
  const path = url.pathname;
  const ip = request.headers.get("cf-connecting-ip") ?? "local";
  const fcmConfigured = Boolean(env.FCM_SERVICE_ACCOUNT) || typeof env.__fcmSend === "function";
  const captureOnly = env.CAPTURE_ONLY === "1" || !fcmConfigured;

  if (path === "/healthz" && request.method === "GET") {
    return json(200, { ok: true, fcm: fcmConfigured ? "configured" : "unconfigured", captureOnly });
  }

  // Registro do aparelho: token FCM -> endpoint único + segredos.
  // pushSecret vai no path do endpoint (o Stoat só conhece ele);
  // deviceSecret autentica busca/status/unregister e nunca vai ao Stoat.
  if (path === "/v1/register" && request.method === "POST") {
    if (rateLimited("register", ip, now)) return json(429, { error: "rate_limited" });
    const body = await request.json().catch(() => null);
    const fcmToken = body?.fcmToken;
    if (typeof fcmToken !== "string" || fcmToken.length < 10 || fcmToken.length > 4096) {
      return json(400, { error: "fcmToken_required" });
    }
    const deviceId = randomToken(18);
    const deviceSecret = randomToken(32);
    const pushSecret = randomToken(32);
    await env.RELAY_KV.put(`dev:${deviceId}`, JSON.stringify({
      fcmToken,
      secretHash: await sha256Hex(deviceSecret),
      pushSecretHash: await sha256Hex(pushSecret),
      createdAt: now,
    }), { expirationTtl: DEVICE_TTL_S });
    return json(201, {
      deviceId,
      deviceSecret,
      endpoint: `${url.origin}/v1/push/${deviceId}/${pushSecret}`,
      captureOnly,
    });
  }

  // Recebimento Web Push (modo captura e normal são o mesmo caminho;
  // captura = sem FCM configurado ou CAPTURE_ONLY=1).
  const pushMatch = path.match(/^\/v1\/push\/([^/]+)\/([^/]+)$/);
  if (pushMatch && request.method === "POST") {
    if (rateLimited("push", ip, now)) return json(429, { error: "rate_limited" });
    const [, deviceId, pushSecret] = pushMatch;
    const device = await getDevice(env, deviceId);
    if (!device || !timingSafeEqual(await sha256Hex(pushSecret), device.pushSecretHash)) {
      // 404/410 faz o pushd remover a assinatura; aqui é endpoint errado.
      return json(404, { error: "unknown_endpoint" });
    }
    const bodyBytes = new Uint8Array(await request.arrayBuffer());
    if (bodyBytes.length === 0 || bodyBytes.length > MAX_BODY_BYTES) {
      return json(413, { error: "body_size" });
    }
    const ttlHeader = Number.parseInt(request.headers.get("ttl") ?? "", 10);
    const ttl = Number.isFinite(ttlHeader)
      ? Math.min(Math.max(ttlHeader, 60), MAX_PACKET_TTL_S)
      : DEFAULT_PACKET_TTL_S;
    const packetId = randomToken(12);
    const headers = {
      "content-encoding": request.headers.get("content-encoding"),
      ttl: request.headers.get("ttl"),
      urgency: request.headers.get("urgency"),
      // aesgcm (draft-ietf-webpush-encryption, o que o pushd oficial
      // usa hoje): salt e chave efêmera vêm nestes headers, não no
      // corpo — sem guardá-los o pacote é indescriptografável.
      // São valores públicos do pacote (salt + chave pública efêmera).
      encryption: request.headers.get("encryption"),
      "crypto-key": request.headers.get("crypto-key"),
      // Authorization (VAPID) não é guardado: é credencial do servidor
      // e o app não precisa dele para descriptografar.
      hasVapid: Boolean(request.headers.get("authorization")),
    };
    await env.RELAY_KV.put(`pkt:${deviceId}:${packetId}`, JSON.stringify({
      body: b64u(bodyBytes),
      headers,
      receivedAt: now,
    }), { expirationTtl: ttl });

    // Wake IMEDIATO depois de guardar o pacote: o log de captura
    // (get+put no KV) saía antes do FCM e atrasava a notificação à
    // toa. Agora ele roda depois, via waitUntil quando houver.
    let wake = "capture";
    if (!captureOnly) {
      try {
        await sendFcmWake(env, device.fcmToken, packetId, now);
        wake = "sent";
      } catch (err) {
        wake = "failed"; // pacote fica guardado; app busca ao abrir
        // Só o status/motivo, nunca token nem segredo (wrangler tail).
        console.error("fcm wake failed:", err?.message ?? "unknown");
      }
    }
    // Log de captura: hora, tamanho, headers não sensíveis. Sem corpo.
    const captureLog = (async () => {
      const capRaw = await env.RELAY_KV.get(`cap:${deviceId}`);
      const cap = capRaw ? JSON.parse(capRaw) : [];
      cap.unshift({ at: now, size: bodyBytes.length, headers, packetId });
      await env.RELAY_KV.put(`cap:${deviceId}`, JSON.stringify(cap.slice(0, MAX_CAPTURE_LOG)), {
        expirationTtl: DEVICE_TTL_S,
      });
    })();
    if (ctx?.waitUntil) ctx.waitUntil(captureLog);
    else await captureLog;
    return json(201, { packetId, wake });
  }

  // Busca dos pacotes pelo app (autenticada pelo segredo do aparelho).
  const packetsMatch = path.match(/^\/v1\/packets\/([^/]+)$/);
  if (packetsMatch && request.method === "GET") {
    if (rateLimited("fetch", ip, now)) return json(429, { error: "rate_limited" });
    const deviceId = packetsMatch[1];
    if (!(await authDevice(env, request, deviceId))) return json(401, { error: "unauthorized" });
    const list = await env.RELAY_KV.list({ prefix: `pkt:${deviceId}:` });
    const packets = [];
    for (const key of list.keys) {
      const raw = await env.RELAY_KV.get(key.name);
      if (!raw) continue;
      const pkt = JSON.parse(raw);
      packets.push({
        packetId: key.name.split(":")[2],
        body: pkt.body,
        headers: pkt.headers,
        receivedAt: pkt.receivedAt,
      });
    }
    packets.sort((a, b) => a.receivedAt - b.receivedAt);
    return json(200, { packets });
  }
  const ackMatch = path.match(/^\/v1\/packets\/([^/]+)\/ack$/);
  if (ackMatch && request.method === "POST") {
    const deviceId = ackMatch[1];
    if (!(await authDevice(env, request, deviceId))) return json(401, { error: "unauthorized" });
    const body = await request.json().catch(() => null);
    const ids = Array.isArray(body?.packetIds) ? body.packetIds.slice(0, 100) : [];
    for (const id of ids) {
      if (/^[A-Za-z0-9_-]{8,64}$/.test(id)) {
        await env.RELAY_KV.delete(`pkt:${deviceId}:${id}`);
      }
    }
    return json(200, { acked: ids.length });
  }

  // Status protegido (modo captura/prova): chegadas sem corpo/conteúdo.
  const statusMatch = path.match(/^\/v1\/status\/([^/]+)$/);
  if (statusMatch && request.method === "GET") {
    const deviceId = statusMatch[1];
    if (!(await authDevice(env, request, deviceId))) return json(401, { error: "unauthorized" });
    const capRaw = await env.RELAY_KV.get(`cap:${deviceId}`);
    const list = await env.RELAY_KV.list({ prefix: `pkt:${deviceId}:` });
    return json(200, {
      captureOnly,
      fcm: fcmConfigured ? "configured" : "unconfigured",
      pendingPackets: list.keys.length,
      arrivals: capRaw ? JSON.parse(capRaw) : [],
    });
  }

  if (path === "/v1/register" && request.method === "DELETE") {
    const deviceId = url.searchParams.get("deviceId") ?? "";
    if (!(await authDevice(env, request, deviceId))) return json(401, { error: "unauthorized" });
    const list = await env.RELAY_KV.list({ prefix: `pkt:${deviceId}:` });
    for (const key of list.keys) await env.RELAY_KV.delete(key.name);
    await env.RELAY_KV.delete(`cap:${deviceId}`);
    await env.RELAY_KV.delete(`dev:${deviceId}`);
    return json(200, { unregistered: true });
  }

  return json(404, { error: "not_found" });
}

export default {
  fetch(request, env, ctx) {
    return handleRequest(request, env, Date.now(), ctx);
  },
};
