// Devices sign with ECDSA P-256, which Android Keystore supports on every version we target.

const encoder = new TextEncoder();

export const fromBase64 = (s: string) => Uint8Array.from(atob(s), (c) => c.charCodeAt(0));
export const toBase64 = (b: ArrayBuffer | Uint8Array) => btoa(String.fromCharCode(...new Uint8Array(b)));
export const toBase64Url = (b: ArrayBuffer | Uint8Array) =>
  toBase64(b).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");

export const randomToken = (bytes = 16) => toBase64Url(crypto.getRandomValues(new Uint8Array(bytes)));

export async function sha256Hex(data: string | ArrayBuffer): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", typeof data === "string" ? encoder.encode(data) : data);
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

export function importVerifyKey(spki: string) {
  return crypto.subtle.importKey("spki", fromBase64(spki), { name: "ECDSA", namedCurve: "P-256" }, false, ["verify"]);
}

/** Java signs in ASN.1 DER. WebCrypto wants the two 32-byte integers back to back. */
export function derToRaw(der: Uint8Array): Uint8Array | null {
  if (der[0] !== 0x30 || der[1] !== der.length - 2) return null;
  const out = new Uint8Array(64);
  let at = 2;
  for (let part = 0; part < 2; part++) {
    if (der[at] !== 0x02) return null;
    const length = der[at + 1];
    let value = der.subarray(at + 2, at + 2 + length);
    if (value.length !== length) return null;
    while (value.length > 32 && value[0] === 0) value = value.subarray(1);
    if (value.length > 32) return null;
    out.set(value, part * 32 + 32 - value.length);
    at += 2 + length;
  }
  return at === der.length ? out : null;
}

export async function verify(signKey: string, signature: string, message: string): Promise<boolean> {
  try {
    const raw = derToRaw(fromBase64(signature));
    if (!raw) return false;
    const key = await importVerifyKey(signKey);
    return await crypto.subtle.verify({ name: "ECDSA", hash: "SHA-256" }, key, raw, encoder.encode(message));
  } catch {
    return false;
  }
}

// The exact strings the app signs. Changing one breaks every installed phone.
export const requestText = (method: string, path: string, time: string, nonce: string, bodyHash: string) =>
  ["famshare-request-v1", method, path, time, nonce, bodyHash].join("\n");
export const memberText = (familyId: string, deviceId: string, signKey: string, encKey: string) =>
  ["famshare-member-v1", familyId, deviceId, signKey, encKey].join("\n");
export const rosterText = (familyId: string, deviceId: string, roster: string) =>
  ["famshare-roster-v1", familyId, deviceId, roster].join("\n");
export const messageText = (from: string, to: string, kind: string, ciphertext: string) =>
  ["famshare-message-v1", from, to, kind, ciphertext].join("\n");
