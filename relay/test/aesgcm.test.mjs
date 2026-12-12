// Vetor do draft-ietf-webpush-encryption-04 §5/Apêndice A ("I am the
// walrus"), descriptografado com os mesmos passos do PushRelay.kt
// (ECDH -> HKDF auth "Content-Encoding: auth" -> contexto "P-256" ->
// CEK/nonce -> AES-128-GCM registro único, padding de 2 bytes).
// Implementação independente (Node crypto): confere o algoritmo,
// não o código Kotlin em si. É o formato que o pushd oficial usa hoje.
import { test } from "node:test";
import assert from "node:assert/strict";
import { createECDH, createHmac, createDecipheriv } from "node:crypto";

const b64u = (s) => Buffer.from(s.replaceAll("-", "+").replaceAll("_", "/"), "base64");
const hmac = (key, data) => createHmac("sha256", key).update(data).digest();
function hkdfExpand(prk, info, length) {
  return createHmac("sha256", prk)
    .update(Buffer.concat([info, Buffer.from([1])]))
    .digest()
    .subarray(0, length);
}

// Extrai parâmetro de header tipo: salt="...";rs=4096 / dh="...";p256ecdsa="..."
function headerParam(header, name) {
  for (const part of header.split(";")) {
    const eq = part.indexOf("=");
    if (eq < 0) continue;
    if (part.slice(0, eq).trim().toLowerCase() === name) {
      return part.slice(eq + 1).trim().replace(/^"|"$/g, "");
    }
  }
  return null;
}

function decryptAesGcm(body, encryptionHeader, cryptoKeyHeader, uaPrivate, uaPublic, authSecret) {
  const salt = b64u(headerParam(encryptionHeader, "salt"));
  const senderPoint = b64u(headerParam(cryptoKeyHeader, "dh"));
  assert.equal(salt.length, 16);
  assert.equal(senderPoint.length, 65);
  const ecdh = createECDH("prime256v1");
  ecdh.setPrivateKey(uaPrivate);
  const ecdhSecret = ecdh.computeSecret(senderPoint);
  const prkCombine = hmac(authSecret, ecdhSecret);
  const ikm = hkdfExpand(
    prkCombine,
    Buffer.concat([Buffer.from("Content-Encoding: auth"), Buffer.from([0])]),
    32,
  );
  const context = Buffer.concat([
    Buffer.from("P-256"), Buffer.from([0]),
    Buffer.from([0, uaPublic.length]), uaPublic,
    Buffer.from([0, senderPoint.length]), senderPoint,
  ]);
  const prk = hmac(salt, ikm);
  const cek = hkdfExpand(prk, Buffer.concat([
    Buffer.from("Content-Encoding: aesgcm"), Buffer.from([0]), context,
  ]), 16);
  const nonce = hkdfExpand(prk, Buffer.concat([
    Buffer.from("Content-Encoding: nonce"), Buffer.from([0]), context,
  ]), 12);
  const decipher = createDecipheriv("aes-128-gcm", cek, nonce);
  decipher.setAuthTag(body.subarray(body.length - 16));
  const padded = Buffer.concat([
    decipher.update(body.subarray(0, body.length - 16)),
    decipher.final(),
  ]);
  const padLen = padded.readUInt16BE(0);
  assert.ok(padded.subarray(2, 2 + padLen).every((b) => b === 0), "padding zeros");
  return padded.subarray(2 + padLen);
}

test("draft-04 §5: descriptografa o exemplo oficial aesgcm", () => {
  const plain = decryptAesGcm(
    b64u("6nqAQUME8hNqw5J3kl8cpVVJylXKYqZOeseZG8UueKpA"),
    'salt="lngarbyKfMoi9Z75xYXmkg"',
    'dh="BNoRDbb84JGm8g5Z5CFxurSqsXWJ11ItfXEWYVLE85Y7CYkDjXsIEc4aqxYaQ1G8BqkXCJ6DPpDrWtdWj_mugHU"',
    b64u("9FWl15_QUQAWDaD3k3l50ZBZQJ4au27F1V4F0uLSD_M"),
    b64u("BCEkBjzL8Z3C-oi2Q7oE5t2Np-p7osjGLg93qUP0wvqRT21EEWyf0cQDQcakQMqz4hQKYOQ3il2nNZct4HgAUQU"),
    b64u("R29vIGdvbyBnJyBqb29iIQ"),
  );
  assert.equal(plain.toString(), "I am the walrus");
});
