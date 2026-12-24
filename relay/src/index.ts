import {
  importVerifyKey,
  memberText,
  messageText,
  randomToken,
  requestText,
  rosterText,
  sha256Hex,
  verify,
} from "./crypto";
import { push } from "./push";

export interface Env {
  DB: D1Database;
  FCM_SERVICE_ACCOUNT?: string;
  ALLOW_NEW_FAMILIES?: string;
}

export const LIMITS = {
  bodyBytes: 128 * 1024,
  ciphertextChars: 5464, // 4 KB as base64
  pushCiphertextChars: 3000, // FCM rejects data above 4 KB; larger messages are fetched instead
  pendingPerDevice: 100,
  devicesPerFamily: 20,
  openInvites: 3,
  inviteMs: 5 * 60_000,
  clockSkewMs: 5 * 60_000,
  databaseBytes: 50 * 1024 * 1024,
  ttlMs: { otp: 10 * 60_000, note: 7 * 24 * 60 * 60_000 },
};

interface Device {
  id: string;
  family_id: string;
  name: string;
  sign_key: string;
  enc_key: string;
  push_token: string | null;
  status: "pending" | "active" | "removed";
  invited_by: string | null;
  proof: string | null;
  endorsement: string | null;
  roster: string | null;
  roster_signature: string | null;
  seen_at: number;
}

class HttpError extends Error {
  constructor(public status: number, message: string) {
    super(message);
  }
}
const fail = (status: number, message: string): never => {
  throw new HttpError(status, message);
};

function text(value: unknown, field: string, max: number): string {
  if (typeof value !== "string" || value.length === 0 || value.length > max) fail(400, `bad ${field}`);
  return value as string;
}

async function deviceKeys(body: Record<string, unknown>) {
  const signKey = text(body.signKey, "signKey", 200);
  await importVerifyKey(signKey).catch(() => fail(400, "bad signKey"));
  return {
    signKey,
    encKey: text(body.encKey, "encKey", 1000),
    name: text(body.name, "name", 40),
    pushToken: body.pushToken === undefined ? null : text(body.pushToken, "pushToken", 500),
  };
}

const publicMember = (d: Device) => ({
  id: d.id,
  name: d.name,
  signKey: d.sign_key,
  encKey: d.enc_key,
  invitedBy: d.invited_by,
  proof: d.proof,
  endorsement: d.endorsement,
  seenAt: d.seen_at,
});

async function authenticate(request: Request, url: URL, body: ArrayBuffer, env: Env): Promise<Device> {
  const id = request.headers.get("x-device") ?? "";
  const time = request.headers.get("x-time") ?? "";
  const nonce = request.headers.get("x-nonce") ?? "";
  const signature = request.headers.get("x-signature") ?? "";
  const now = Date.now();
  if (!(Math.abs(now - Number(time)) <= LIMITS.clockSkewMs)) fail(401, "bad time");
  if (nonce.length < 8 || nonce.length > 64) fail(401, "bad nonce");

  const device = await env.DB.prepare("SELECT * FROM devices WHERE id = ? AND status != 'removed'")
    .bind(id)
    .first<Device>();
  const signed = requestText(request.method, url.pathname + url.search, time, nonce, await sha256Hex(body));
  if (!device || !(await verify(device.sign_key, signature, signed))) return fail(401, "not signed by a member");

  // Stored only after the signature check, so strangers cannot fill the table.
  const fresh = await env.DB.prepare("INSERT OR IGNORE INTO nonces (device_id, nonce, expires_at) VALUES (?, ?, ?)")
    .bind(device.id, nonce, now + 2 * LIMITS.clockSkewMs)
    .run();
  if (fresh.meta.changes === 0) fail(401, "replayed request");
  await env.DB.prepare("UPDATE devices SET seen_at = ? WHERE id = ?").bind(now, device.id).run();
  return device;
}

async function notify(env: Env, device: Device, data: Record<string, string>, ttlMs: number) {
  if (!device.push_token) return console.log(`push ${data.type}: skipped, no token`);
  try {
    const alive = await push(env.FCM_SERVICE_ACCOUNT, device.push_token, data, Math.floor(ttlMs / 1000));
    if (!alive) await env.DB.prepare("UPDATE devices SET push_token = NULL WHERE id = ?").bind(device.id).run();
  } catch (error) {
    console.error("push error", error instanceof Error ? error.message : "unknown");
  }
}

const activeDevices = async (env: Env, familyId: string) =>
  (
    await env.DB.prepare("SELECT * FROM devices WHERE family_id = ? AND status = 'active' ORDER BY created_at")
      .bind(familyId)
      .all<Device>()
  ).results;

async function createFamily(env: Env, body: Record<string, unknown>) {
  const keys = await deviceKeys(body);
  const familyId = randomToken();
  const deviceId = randomToken();
  const now = Date.now();
  // The condition is part of the insert, so two phones racing cannot both create the first family.
  const open = env.ALLOW_NEW_FAMILIES === "true" ? 1 : 0;
  const created = await env.DB.prepare(
    "INSERT INTO families (id, created_at) SELECT ?, ? WHERE ? = 1 OR NOT EXISTS (SELECT 1 FROM families)",
  )
    .bind(familyId, now, open)
    .run();
  if (created.meta.changes === 0) fail(403, "this relay does not accept new families");
  await env.DB.prepare(
    "INSERT INTO devices (id, family_id, name, sign_key, enc_key, push_token, status, created_at, seen_at) VALUES (?, ?, ?, ?, ?, ?, 'active', ?, ?)",
  )
    .bind(deviceId, familyId, keys.name, keys.signKey, keys.encKey, keys.pushToken, now, now)
    .run();
  return { familyId, deviceId };
}

async function join(env: Env, body: Record<string, unknown>, ctx: ExecutionContext) {
  const keys = await deviceKeys(body);
  const tokenHash = await sha256Hex(text(body.token, "token", 100));
  const proof = body.proof === undefined ? null : text(body.proof, "proof", 100);
  // Deleting and reading in one statement makes the token single use.
  const invite = await env.DB.prepare("DELETE FROM invites WHERE token_hash = ? AND expires_at > ? RETURNING *")
    .bind(tokenHash, Date.now())
    .first<{ family_id: string; created_by: string }>();
  if (!invite) return fail(403, "invite is used or expired");

  const members = await activeDevices(env, invite.family_id);
  const inviter = members.find((d) => d.id === invite.created_by);
  if (!inviter) return fail(403, "inviter is no longer a member");

  const deviceId = randomToken();
  const now = Date.now();
  await env.DB.prepare(
    "INSERT INTO devices (id, family_id, name, sign_key, enc_key, push_token, status, invited_by, proof, created_at, seen_at) VALUES (?, ?, ?, ?, ?, ?, 'pending', ?, ?, ?, ?)",
  )
    .bind(deviceId, invite.family_id, keys.name, keys.signKey, keys.encKey, keys.pushToken, inviter.id, proof, now, now)
    .run();
  ctx.waitUntil(notify(env, inviter, { type: "join", deviceId }, LIMITS.inviteMs));
  return { familyId: invite.family_id, deviceId, inviter: publicMember(inviter) };
}

async function createInvite(env: Env, me: Device) {
  const now = Date.now();
  const counts = await env.DB.prepare(
    `SELECT (SELECT COUNT(*) FROM devices WHERE family_id = ?1 AND status != 'removed') AS devices,
            (SELECT COUNT(*) FROM invites WHERE family_id = ?1 AND expires_at > ?2) AS invites`,
  )
    .bind(me.family_id, now)
    .first<{ devices: number; invites: number }>();
  if (counts!.devices + counts!.invites >= LIMITS.devicesPerFamily) fail(409, "family is full");
  if (counts!.invites >= LIMITS.openInvites) fail(429, "too many open invites");
  const token = randomToken(32);
  const expiresAt = now + LIMITS.inviteMs;
  await env.DB.prepare("INSERT INTO invites (token_hash, family_id, created_by, expires_at) VALUES (?, ?, ?, ?)")
    .bind(await sha256Hex(token), me.family_id, me.id, expiresAt)
    .run();
  return { token, expiresAt };
}

/** Only the phone that showed the QR code can approve, because only it compared the words. */
async function approve(env: Env, me: Device, id: string, body: Record<string, unknown>, ctx: ExecutionContext) {
  const joining = await env.DB.prepare("SELECT * FROM devices WHERE id = ? AND invited_by = ? AND status = 'pending'")
    .bind(id, me.id)
    .first<Device>();
  if (!joining) return fail(404, "no such join request");

  const name = text(body.name, "name", 40);
  const endorsement = text(body.endorsement, "endorsement", 200);
  const roster = text(body.roster, "roster", 40_000);
  const rosterSignature = text(body.rosterSignature, "rosterSignature", 200);
  const member = memberText(me.family_id, joining.id, joining.sign_key, joining.enc_key);
  if (!(await verify(me.sign_key, endorsement, member))) fail(400, "bad endorsement");
  if (!(await verify(me.sign_key, rosterSignature, rosterText(me.family_id, joining.id, roster)))) {
    fail(400, "bad rosterSignature");
  }
  await env.DB.prepare(
    "UPDATE devices SET status = 'active', name = ?, endorsement = ?, roster = ?, roster_signature = ? WHERE id = ?",
  )
    .bind(name, endorsement, roster, rosterSignature, joining.id)
    .run();
  ctx.waitUntil(notify(env, joining, { type: "joined" }, LIMITS.inviteMs));
  for (const other of await activeDevices(env, me.family_id)) {
    if (other.id !== me.id && other.id !== joining.id) {
      ctx.waitUntil(notify(env, other, { type: "members" }, LIMITS.ttlMs.note));
    }
  }
  return { ok: true };
}

async function send(env: Env, me: Device, body: Record<string, unknown>, ctx: ExecutionContext) {
  const kind = body.kind === "otp" || body.kind === "note" ? body.kind : fail(400, "bad kind");
  const items = Array.isArray(body.items) ? (body.items as Record<string, unknown>[]) : fail(400, "bad items");
  if (items.length === 0 || items.length >= LIMITS.devicesPerFamily) fail(400, "bad items");

  const size = await env.DB.prepare("SELECT 1").run();
  if (size.meta.size_after > LIMITS.databaseBytes) fail(507, "relay storage is full");

  const members = new Map((await activeDevices(env, me.family_id)).map((d) => [d.id, d]));
  const now = Date.now();
  const expiresAt = now + LIMITS.ttlMs[kind];
  const accepted: { id: string; to: Device; ciphertext: string; signature: string }[] = [];
  const skipped: string[] = [];
  for (const item of items) {
    const to = text(item?.to, "to", 40);
    const ciphertext = text(item.ciphertext, "ciphertext", LIMITS.ciphertextChars);
    const signature = text(item.signature, "signature", 200);
    const target = members.get(to);
    if (!target || to === me.id) {
      skipped.push(to);
      continue;
    }
    if (!(await verify(me.sign_key, signature, messageText(me.id, to, kind, ciphertext)))) fail(400, "bad signature");
    accepted.push({ id: randomToken(), to: target, ciphertext, signature });
  }

  if (accepted.length > 0) {
    await env.DB.batch(
      accepted.flatMap((m) => [
        env.DB.prepare(
          "INSERT INTO messages (id, family_id, from_device, to_device, kind, ciphertext, signature, created_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
        ).bind(m.id, me.family_id, me.id, m.to.id, kind, m.ciphertext, m.signature, now, expiresAt),
        env.DB.prepare(
          "DELETE FROM messages WHERE to_device = ?1 AND id NOT IN (SELECT id FROM messages WHERE to_device = ?1 ORDER BY created_at DESC, rowid DESC LIMIT ?2)",
        ).bind(m.to.id, LIMITS.pendingPerDevice),
      ]),
    );
  }
  for (const m of accepted) {
    const data: Record<string, string> = { type: "message", id: m.id };
    if (m.ciphertext.length <= LIMITS.pushCiphertextChars) {
      Object.assign(data, { from: me.id, kind, ciphertext: m.ciphertext, signature: m.signature });
    }
    ctx.waitUntil(notify(env, m.to, data, LIMITS.ttlMs[kind]));
  }
  return { sent: accepted.map((m) => m.to.id), skipped, expiresAt };
}

async function route(request: Request, env: Env, ctx: ExecutionContext): Promise<unknown> {
  const url = new URL(request.url);
  const { pathname } = url;
  const at = `${request.method} ${pathname}`;
  if (Number(request.headers.get("content-length") ?? 0) > LIMITS.bodyBytes) fail(413, "too large");
  const raw = await request.arrayBuffer();
  if (raw.byteLength > LIMITS.bodyBytes) fail(413, "too large");
  const json = (): Record<string, unknown> => {
    try {
      const value = JSON.parse(new TextDecoder().decode(raw));
      if (value && typeof value === "object" && !Array.isArray(value)) return value;
    } catch {
      // fall through to the error below
    }
    return fail(400, "bad JSON");
  };

  if (at === "POST /families") return createFamily(env, json());
  if (at === "POST /join") return join(env, json(), ctx);

  const me = await authenticate(request, url, raw, env);

  // The one route a phone may call while it waits for approval.
  if (at === "GET /me") {
    return {
      id: me.id,
      familyId: me.family_id,
      status: me.status,
      endorsement: me.endorsement,
      roster: me.roster,
      rosterSignature: me.roster_signature,
    };
  }
  if (me.status !== "active") fail(403, "not approved yet");

  if (at === "POST /invites") return createInvite(env, me);
  if (at === "GET /members") return { members: (await activeDevices(env, me.family_id)).map(publicMember) };
  if (at === "PUT /push-token") {
    await env.DB.prepare("UPDATE devices SET push_token = ? WHERE id = ?")
      .bind(text(json().pushToken, "pushToken", 500), me.id)
      .run();
    return { ok: true };
  }
  if (at === "GET /joins") {
    const { results } = await env.DB.prepare("SELECT * FROM devices WHERE invited_by = ? AND status = 'pending'")
      .bind(me.id)
      .all<Device>();
    return { joins: results.map(publicMember) };
  }
  if (at === "POST /messages") return send(env, me, json(), ctx);
  if (at === "GET /messages") {
    const { results } = await env.DB.prepare(
      `SELECT id, from_device AS "from", kind, ciphertext, signature, created_at AS createdAt, expires_at AS expiresAt
       FROM messages WHERE to_device = ? AND expires_at > ? ORDER BY created_at, rowid`,
    )
      .bind(me.id, Date.now())
      .all();
    return { messages: results };
  }

  const [, resource, id, action] = pathname.split("/");
  if (request.method === "DELETE" && resource === "messages" && id && !action) {
    await env.DB.prepare("DELETE FROM messages WHERE id = ? AND to_device = ?").bind(id, me.id).run();
    return { ok: true };
  }
  if (request.method === "POST" && resource === "joins" && id && action === "approve") {
    return approve(env, me, id, json(), ctx);
  }
  if (request.method === "POST" && resource === "joins" && id && action === "reject") {
    await env.DB.prepare("DELETE FROM devices WHERE id = ? AND invited_by = ? AND status = 'pending'")
      .bind(id, me.id)
      .run();
    return { ok: true };
  }
  if (request.method === "DELETE" && resource === "members" && id && !action) {
    const removed = await env.DB.prepare(
      "UPDATE devices SET status = 'removed', push_token = NULL WHERE id = ? AND family_id = ? AND status = 'active'",
    )
      .bind(id, me.family_id)
      .run();
    if (removed.meta.changes === 0) fail(404, "no such member");
    await env.DB.batch([
      env.DB.prepare("DELETE FROM messages WHERE to_device = ?1 OR from_device = ?1").bind(id),
      env.DB.prepare("DELETE FROM invites WHERE created_by = ?").bind(id),
      env.DB.prepare("DELETE FROM devices WHERE invited_by = ? AND status = 'pending'").bind(id),
    ]);
    return { ok: true };
  }
  return fail(404, "not found");
}

export async function cleanUp(env: Env, now = Date.now()) {
  await env.DB.batch([
    env.DB.prepare("DELETE FROM messages WHERE expires_at <= ?").bind(now),
    env.DB.prepare("DELETE FROM invites WHERE expires_at <= ?").bind(now),
    env.DB.prepare("DELETE FROM nonces WHERE expires_at <= ?").bind(now),
    // Join requests nobody answered.
    env.DB.prepare("DELETE FROM devices WHERE status = 'pending' AND created_at <= ?").bind(now - LIMITS.inviteMs * 2),
  ]);
}

export default {
  async fetch(request, env, ctx) {
    try {
      return Response.json(await route(request, env, ctx));
    } catch (error) {
      if (error instanceof HttpError) return Response.json({ error: error.message }, { status: error.status });
      console.error("unhandled", error instanceof Error ? error.message : "unknown");
      return Response.json({ error: "internal error" }, { status: 500 });
    }
  },
  async scheduled(_event, env) {
    await cleanUp(env);
  },
} satisfies ExportedHandler<Env>;
