// Vetor oficial RFC 8291 §5/Apêndice A, descriptografado com os mesmos
// passos do PushRelay.kt (ECDH -> HKDF auth -> CEK/nonce -> AES-128-GCM
// por registro, delimitador de padding). Implementação independente
// (Node crypto) para conferir o algoritmo, não o código Kotlin em si.
import { test } from "node:test";
import assert from "node:assert/strict";
import { createECDH, createHmac, createDecipheriv } from "node:crypto";

const b64u = (s) => Buffer.from(s.replaceAll("-", "+").replaceAll("_", "/"), "base64");

function hkdfExpand(prk, info, length) {
  return createHmac("sha256", prk)
    .update(Buffer.concat([info, Buffer.from([1])]))
    .digest()
    .subarray(0, length);
}
const hmac = (key, data) => createHmac("sha256", key).update(data).digest();

function decryptWebPush(body, uaPrivate, uaPublic, authSecret) {
  const salt = body.subarray(0, 16);
  const recordSize = body.readUInt32BE(16);
  const idLen = body[20];
  const senderPoint = body.subarray(21, 21 + idLen);
  const ecdh = createECDH("prime256v1");
  ecdh.setPrivateKey(uaPrivate);
  const ecdhSecret = ecdh.computeSecret(senderPoint);
  const prkKey = hmac(authSecret, ecdhSecret);
  const info = Buffer.concat([
    Buffer.from("WebPush: info"), Buffer.from([0]), uaPublic, senderPoint,
  ]);
  const ikm = hkdfExpand(prkKey, info, 32);
  const prk = hmac(salt, ikm);
  const cek = hkdfExpand(prk, Buffer.concat([Buffer.from("Content-Encoding: aes128gcm"), Buffer.from([0])]), 16);
  const nonce = hkdfExpand(prk, Buffer.concat([Buffer.from("Content-Encoding: nonce"), Buffer.from([0])]), 12);
  const chunks = [];
  let offset = 21 + idLen;
  let sequence = 0;
  while (offset < body.length) {
    const end = Math.min(offset + recordSize, body.length);
    const record = body.subarray(offset, end);
    const recordNonce = Buffer.from(nonce);
    let seq = sequence;
    for (let i = 11; i >= 4; i--) { recordNonce[i] ^= seq & 0xff; seq >>= 8; }
    const decipher = createDecipheriv("aes-128-gcm", cek, recordNonce);
    decipher.setAuthTag(record.subarray(record.length - 16));
    const plain = Buffer.concat([
      decipher.update(record.subarray(0, record.length - 16)),
      decipher.final(),
    ]);
    let last = plain.length - 1;
    while (last >= 0 && plain[last] === 0) last--;
    assert.ok(plain[last] === 1 || plain[last] === 2, "delimitador");
    chunks.push(plain.subarray(0, last));
    offset = end;
    sequence++;
  }
  return Buffer.concat(chunks);
}

test("RFC 8291 §5: descriptografa o exemplo oficial", () => {
  const body = b64u(
    "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27ml" +
    "mlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPT" +
    "pK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN",
  );
  assert.equal(body.length, 144);
  const plain = decryptWebPush(
    body,
    b64u("q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94"),
    b64u("BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4"),
    b64u("BTBZMqHH6r4Tts7J_aSIgg"),
  );
  assert.equal(plain.toString(), "When I grow up, I want to be a watermelon");
});
