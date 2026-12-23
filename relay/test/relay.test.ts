import { applyD1Migrations, createExecutionContext, waitOnExecutionContext } from "cloudflare:test";
import { env as rawEnv } from "cloudflare:workers";
import { beforeEach, describe, expect, it } from "vitest";
import { derToRaw, memberText, messageText, requestText, rosterText, sha256Hex, toBase64 } from "../src/crypto";
import worker, { cleanUp, LIMITS, type Env } from "../src/index";

const env = rawEnv as unknown as Env & { TEST_MIGRATIONS: Parameters<typeof applyD1Migrations>[1] };

// Encodes the way Java does, so the tests cover the DER path the phones will use.
function rawToDer(raw: Uint8Array) {
  const int = (v: Uint8Array) => {
    let start = 0;
    while (start < v.length - 1 && v[start] === 0) start++;
    const body = [...v.subarray(start)];
    if (body[0] & 0x80) body.unshift(0);
    return [0x02, body.length, ...body];
  };
  const parts = [...int(raw.subarray(0, 32)), ...int(raw.subarray(32))];
  return new Uint8Array([0x30, parts.length, ...parts]);
}

async function phone() {
  const pair = (await crypto.subtle.generateKey({ name: "ECDSA", namedCurve: "P-256" }, true, [
    "sign",
    "verify",
  ])) as CryptoKeyPair;
  const signKey = toBase64((await crypto.subtle.exportKey("spki", pair.publicKey)) as ArrayBuffer);
  const sign = async (message: string) => {
    const raw = await crypto.subtle.sign(
      { name: "ECDSA", hash: "SHA-256" },
      pair.privateKey,
      new TextEncoder().encode(message),
    );
    return toBase64(rawToDer(new Uint8Array(raw)));
  };
  return { id: "", familyId: "", signKey, encKey: "enc-key", sign };
}
type Phone = Awaited<ReturnType<typeof phone>>;

async function call(method: string, path: string, body?: unknown, as?: Phone, headers?: Record<string, string>) {
  const payload = body === undefined ? "" : JSON.stringify(body);
  const signed: Record<string, string> = {};
  if (as) {
    const time = String(Date.now());
    const nonce = crypto.randomUUID();
    const hash = await sha256Hex(payload);
    Object.assign(signed, {
      "x-device": as.id,
      "x-time": time,
      "x-nonce": nonce,
      "x-signature": await as.sign(requestText(method, path, time, nonce, hash)),
    });
  }
  const ctx = createExecutionContext();
  const request = new Request(`https://relay.test${path}`, {
    method,
    headers: { ...signed, ...headers },
    body: payload || undefined,
  });
  const response = await worker.fetch!(request as any, env, ctx);
  await waitOnExecutionContext(ctx);
  return { status: response.status, body: (await response.json()) as any };
}

async function founder() {
  const me = await phone();
  const made = await call("POST", "/families", { name: "Dad", signKey: me.signKey, encKey: me.encKey });
  expect(made.status).toBe(200);
  me.id = made.body.deviceId;
  me.familyId = made.body.familyId;
  return me;
}

async function requestJoin(inviter: Phone) {
  const invite = await call("POST", "/invites", undefined, inviter);
  const me = await phone();
  const body = { token: invite.body.token, name: "Moto G45", signKey: me.signKey, encKey: me.encKey, proof: "proof" };
  const joined = await call("POST", "/join", body);
  me.id = joined.body.deviceId;
  me.familyId = joined.body.familyId;
  return { me, body };
}

async function approve(inviter: Phone, joining: Phone, name = "Mum") {
  const roster = JSON.stringify([inviter.id]);
  return call(
    "POST",
    `/joins/${joining.id}/approve`,
    {
      name,
      roster,
      endorsement: await inviter.sign(memberText(inviter.familyId, joining.id, joining.signKey, joining.encKey)),
      rosterSignature: await inviter.sign(rosterText(inviter.familyId, joining.id, roster)),
    },
    inviter,
  );
}

async function family() {
  const dad = await founder();
  const { me: mum } = await requestJoin(dad);
  expect((await approve(dad, mum)).status).toBe(200);
  return { dad, mum };
}

async function sendTo(from: Phone, to: Phone, ciphertext = "c2VjcmV0", kind = "otp") {
  const signature = await from.sign(messageText(from.id, to.id, kind, ciphertext));
  return call("POST", "/messages", { kind, items: [{ to: to.id, ciphertext, signature }] }, from);
}

beforeEach(async () => {
  await applyD1Migrations(env.DB, env.TEST_MIGRATIONS);
  await env.DB.batch(
    ["messages", "invites", "nonces", "devices", "families"].map((t) => env.DB.prepare(`DELETE FROM ${t}`)),
  );
});

describe("families and pairing", () => {
  it("accepts only one family by default", async () => {
    await founder();
    const other = await phone();
    const result = await call("POST", "/families", { name: "x", signKey: other.signKey, encKey: "k" });
    expect(result.status).toBe(403);
  });

  it("keeps a new phone out until its inviter approves", async () => {
    const dad = await founder();
    const { me: mum } = await requestJoin(dad);
    expect((await call("GET", "/me", undefined, mum)).body.status).toBe("pending");
    expect((await call("GET", "/members", undefined, mum)).status).toBe(403);
    expect((await call("GET", "/joins", undefined, dad)).body.joins).toMatchObject([{ proof: "proof" }]);

    await approve(dad, mum);
    const members = (await call("GET", "/members", undefined, mum)).body.members;
    expect(members.map((m: any) => m.name)).toEqual(["Dad", "Mum"]);
    expect((await call("GET", "/me", undefined, mum)).body.roster).toBe(JSON.stringify([dad.id]));
  });

  it("uses an invite once", async () => {
    const dad = await founder();
    const { body } = await requestJoin(dad);
    expect((await call("POST", "/join", body)).status).toBe(403);
  });

  it("does not let another member approve", async () => {
    const { dad, mum } = await family();
    const { me: riya } = await requestJoin(dad);
    expect((await approve(mum, riya)).status).toBe(404);
  });

  it("rejects an endorsement signed by someone else", async () => {
    const dad = await founder();
    const { me: mum } = await requestJoin(dad);
    const result = await approve({ ...dad, sign: mum.sign, id: dad.id }, mum);
    expect(result.status).toBe(401);
  });

  it("limits open invites", async () => {
    const dad = await founder();
    for (let i = 0; i < LIMITS.openInvites; i++) await call("POST", "/invites", undefined, dad);
    expect((await call("POST", "/invites", undefined, dad)).status).toBe(429);
  });
});

describe("request signing", () => {
  it("rejects a replayed or stale request", async () => {
    const dad = await founder();
    const headers = async (time: string) => ({
      "x-device": dad.id,
      "x-time": time,
      "x-nonce": "nonce-0001",
      "x-signature": await dad.sign(requestText("GET", "/members", time, "nonce-0001", await sha256Hex(""))),
    });
    const fresh = await headers(String(Date.now()));
    expect((await call("GET", "/members", undefined, undefined, fresh)).status).toBe(200);
    expect((await call("GET", "/members", undefined, undefined, fresh)).status).toBe(401);
    const stale = await headers(String(Date.now() - 2 * LIMITS.clockSkewMs));
    expect((await call("GET", "/members", undefined, undefined, stale)).status).toBe(401);
  });

  it("rejects malformed DER", () => {
    expect(derToRaw(new Uint8Array([1, 2, 3]))).toBeNull();
  });
});

describe("messages", () => {
  it("delivers to the recipient until acknowledged", async () => {
    const { dad, mum } = await family();
    expect((await sendTo(mum, dad)).body.sent).toEqual([dad.id]);
    const [message] = (await call("GET", "/messages", undefined, dad)).body.messages;
    expect(message).toMatchObject({ from: mum.id, kind: "otp", ciphertext: "c2VjcmV0" });

    // Only the recipient can delete it.
    await call("DELETE", `/messages/${message.id}`, undefined, mum);
    expect((await call("GET", "/messages", undefined, dad)).body.messages).toHaveLength(1);
    await call("DELETE", `/messages/${message.id}`, undefined, dad);
    expect((await call("GET", "/messages", undefined, dad)).body.messages).toHaveLength(0);
  });

  it("refuses a message whose signature does not match", async () => {
    const { dad, mum } = await family();
    const signature = await mum.sign(messageText(mum.id, dad.id, "otp", "original"));
    const items = [{ to: dad.id, ciphertext: "swapped", signature }];
    expect((await call("POST", "/messages", { kind: "otp", items }, mum)).status).toBe(400);
  });

  it("refuses oversized ciphertext", async () => {
    const { dad, mum } = await family();
    expect((await sendTo(mum, dad, "a".repeat(LIMITS.ciphertextChars + 1))).status).toBe(400);
  });

  it("keeps only the newest messages per device", async () => {
    const { dad, mum } = await family();
    for (let i = 0; i <= LIMITS.pendingPerDevice; i++) await sendTo(mum, dad, `m${i}`);
    const { messages } = (await call("GET", "/messages", undefined, dad)).body;
    expect(messages).toHaveLength(LIMITS.pendingPerDevice);
    expect(messages[0].ciphertext).toBe("m1");
  });

  it("deletes expired messages", async () => {
    const { dad, mum } = await family();
    await sendTo(mum, dad, "otp", "otp");
    await sendTo(mum, dad, "note", "note");
    await cleanUp(env, Date.now() + LIMITS.ttlMs.otp + 1);
    const { messages } = (await call("GET", "/messages", undefined, dad)).body;
    expect(messages.map((m: any) => m.kind)).toEqual(["note"]);
  });

  it("cuts off a removed member", async () => {
    const { dad, mum } = await family();
    await sendTo(dad, mum);
    expect((await call("DELETE", `/members/${mum.id}`, undefined, dad)).status).toBe(200);
    expect((await call("GET", "/messages", undefined, mum)).status).toBe(401);
    expect((await sendTo(dad, mum)).body.skipped).toEqual([mum.id]);
  });
});
