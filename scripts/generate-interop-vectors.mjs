#!/usr/bin/env node
// Generates deterministic cross-platform crypto interop vectors from @sealdrop/crypto
// for apps/android/core/src/test/resources/interop-vectors.json.
// Run with: npx --yes tsx apps/android/scripts/generate-interop-vectors.mjs

import { mkdirSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import {
  buildAccessCodeLink,
  buildPassphraseLink,
  createChainedHasher,
  deriveChunkIv,
  encryptChunk,
  encryptHandoffUrl,
  encryptMetadata,
  enhancedPaddedSize,
  exportPublicKey,
  fromBase64Url,
  generateFileKey,
  generateIV,
  generateOwnerKeyPair,
  generateOwnerKeyPairV2,
  maximumPaddedSize,
  paddedLength,
  privateKeyToFragment,
  toBase64Url,
  wrapFileKey,
  wrapFileKeyV2,
  wrapKeyWithAccessCode,
  wrapKeyWithPassphrase,
} from "../../../packages/crypto/src/index.ts";

const scriptDir = dirname(fileURLToPath(import.meta.url));
const outPath = join(scriptDir, "../core/src/test/resources/interop-vectors.json");

function b64(bytes) {
  const u8 = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
  return toBase64Url(u8.buffer.slice(u8.byteOffset, u8.byteOffset + u8.byteLength));
}

function deterministicBytes(length, seed) {
  const out = new Uint8Array(length);
  let x = seed >>> 0;
  for (let i = 0; i < length; i++) {
    x = (Math.imul(x, 1664525) + 1013904223) >>> 0;
    out[i] = (x >>> 24) & 0xff;
  }
  return out;
}

const fileKey = await generateFileKey();
const rawFileKey = await crypto.subtle.exportKey("raw", fileKey);
const baseIv = generateIV();

// Streaming chunks (using small chunkSizeBytes=1024 to keep JSON fixture compact while testing multi-chunk + IV derivation)
const chunk0 = deterministicBytes(1024, 1);
const chunk1 = deterministicBytes(1024, 2);
const chunk2 = deterministicBytes(300, 3);
const plainChunks = [chunk0, chunk1, chunk2];

const encryptedChunks = [];
const hasher = createChainedHasher();
for (let i = 0; i < plainChunks.length; i++) {
  const c = plainChunks[i];
  await hasher.update(c);
  const enc = await encryptChunk(c.buffer.slice(c.byteOffset, c.byteOffset + c.byteLength), fileKey, baseIv, i);
  encryptedChunks.push(b64(enc));
}
const chainedSha256 = b64(hasher.digest());

const derivedIvs = Object.fromEntries(
  [0, 1, 2, 5_000_000_000].map((idx) => [String(idx), b64(deriveChunkIv(baseIv, idx))]),
);

// Metadata
const metadataObj = {
  filename: "report-čřž-测试.pdf",
  mimeType: "application/pdf",
  sizeBytes: 2348,
  storageFormat: "stream-v1",
  chunkSizeBytes: 1024,
  chunkCount: 3,
  padded: true,
  note: "Encrypted note with unicode: Příliš žluťoučký kůň",
  sha256: chainedSha256,
};
const metadataIv = generateIV();
const encryptedMetadata = await encryptMetadata(metadataObj, fileKey, metadataIv);

// Padding
const padding = {
  standard: Object.fromEntries([0, 1, 4096, 4097].map((n) => [String(n), paddedLength(n)])),
  enhanced: Object.fromEntries([0, 1, 1048576, 1048577].map((n) => [String(n), enhancedPaddedSize(n)])),
  maximum: Object.fromEntries(
    [1, 10_000_000, 10_000_001, 1_073_741_824, 2_000_000_000].map((n) => [String(n), maximumPaddedSize(n)]),
  ),
};

// Passphrase & access code
const fileId = "0123456789abcdef0123456789abcdef";
const passText = "correct-horse-battery-staple";
const wrappedPass = await wrapKeyWithPassphrase(fileKey, passText);
const accessCode = "A7KP-2M9Q";
const wrappedAc = await wrapKeyWithAccessCode(fileKey, accessCode);

// Handoff
const handoffUrl = `https://sealdrop.io/s/${fileId}#key=${b64(rawFileKey)}`;
const handoff = await encryptHandoffUrl(handoffUrl);

// X-Wing v2
const dropId = "fedcba9876543210fedcba9876543210";
const xwingKp = await generateOwnerKeyPairV2();
const xwingWrapped = await wrapFileKeyV2(fileKey, xwingKp.publicKey, dropId);

// Legacy P-256 v1
const p256Kp = await generateOwnerKeyPair();
const p256Pub = await exportPublicKey(p256Kp.publicKey);
const p256PrivFrag = await privateKeyToFragment(p256Kp.privateKey);
const p256Wrapped = await wrapFileKey(fileKey, p256Kp.publicKey);

const vectors = {
  schema: "sealdrop-android-interop-v1",
  streaming: {
    fileKey: b64(rawFileKey),
    baseIv: b64(baseIv),
    chunkSizeBytes: 1024,
    plainChunks: plainChunks.map(b64),
    encryptedChunks,
    derivedIvs,
    chainedSha256,
  },
  metadata: {
    metadataIv: b64(metadataIv),
    encryptedMetadata: b64(encryptedMetadata),
    plain: metadataObj,
  },
  padding,
  passphrase: {
    fileId,
    passphrase: passText,
    wrappedKey: wrappedPass.wrappedKey,
    salt: b64(wrappedPass.salt),
    iv: b64(wrappedPass.iv),
    link: buildPassphraseLink(fileId, wrappedPass.wrappedKey, wrappedPass.salt, wrappedPass.iv, "https://sealdrop.io"),
  },
  accessCode: {
    fileId,
    code: accessCode,
    wrappedKey: wrappedAc.wrappedKey,
    salt: b64(wrappedAc.salt),
    iv: b64(wrappedAc.iv),
    link: buildAccessCodeLink(fileId, wrappedAc.wrappedKey, wrappedAc.salt, wrappedAc.iv, "https://sealdrop.io"),
  },
  handoff: {
    url: handoffUrl,
    handoffId: handoff.handoffId,
    secret: handoff.secret,
    displayCode: handoff.displayCode,
    encryptedPayload: handoff.encryptedPayload,
    payloadIv: handoff.payloadIv,
    kdfSalt: handoff.kdfSalt,
    kdfIterations: handoff.kdfIterations,
  },
  xwing: {
    dropId,
    fileKey: b64(rawFileKey),
    publicKey: xwingKp.publicKey,
    privateKeyFragment: xwingKp.privateKeyFragment,
    wrappedKey: xwingWrapped.wrappedKey,
    kemCiphertext: xwingWrapped.kemCiphertext,
    wrappedKeyIv: xwingWrapped.wrappedKeyIv,
  },
  p256: {
    fileKey: b64(rawFileKey),
    publicKey: p256Pub,
    privateKeyFragment: p256PrivFrag,
    wrappedKey: p256Wrapped.wrappedKey,
    ephemeralPublicKey: p256Wrapped.ephemeralPublicKey,
    wrappedKeyIv: p256Wrapped.wrappedKeyIv,
  },
};

// Sanity round-trip check for b64 decoding length on X-Wing
if (fromBase64Url(xwingKp.publicKey).byteLength !== 1216) throw new Error("bad xwing pk len");
if (fromBase64Url(xwingWrapped.kemCiphertext).byteLength !== 1120) throw new Error("bad xwing ct len");

mkdirSync(dirname(outPath), { recursive: true });
writeFileSync(outPath, JSON.stringify(vectors, null, 2) + "\n", "utf8");
console.log(`Wrote interop vectors to ${outPath}`);
