// Firebase Cloud Messaging, HTTP v1. Does nothing until the FCM_SERVICE_ACCOUNT secret is set.

import { fromBase64, toBase64Url } from "./crypto";

interface ServiceAccount {
  project_id: string;
  client_email: string;
  private_key: string;
}

let cached: { email: string; token: string; expiresAt: number } | undefined;

async function accessToken(account: ServiceAccount): Promise<string> {
  const now = Math.floor(Date.now() / 1000);
  if (cached && cached.email === account.client_email && cached.expiresAt > now + 60) return cached.token;

  const encode = (value: object) => toBase64Url(new TextEncoder().encode(JSON.stringify(value)));
  const unsigned = `${encode({ alg: "RS256", typ: "JWT" })}.${encode({
    iss: account.client_email,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600,
  })}`;
  const pem = account.private_key.replace(/-----[^-]+-----|\s/g, "");
  const key = await crypto.subtle.importKey(
    "pkcs8",
    fromBase64(pem),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const signature = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(unsigned));

  const response = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion: `${unsigned}.${toBase64Url(signature)}`,
    }),
  });
  if (!response.ok) throw new Error(`token exchange failed: ${response.status}`);
  const body = await response.json<{ access_token: string; expires_in: number }>();
  cached = { email: account.client_email, token: body.access_token, expiresAt: now + body.expires_in };
  return body.access_token;
}

async function errorCode(response: Response): Promise<string> {
  const body = await response
    .json<{ error?: { status?: string; details?: { errorCode?: string }[] } }>()
    .catch(() => undefined);
  return body?.error?.details?.find((detail) => detail.errorCode)?.errorCode ?? body?.error?.status ?? "";
}

/** Returns false when Firebase says the token is dead and should be forgotten. */
export async function push(
  secret: string | undefined,
  token: string,
  data: Record<string, string>,
  ttlSeconds: number,
): Promise<boolean> {
  if (!secret) return true;
  const account = JSON.parse(secret) as ServiceAccount;
  const response = await fetch(`https://fcm.googleapis.com/v1/projects/${account.project_id}/messages:send`, {
    method: "POST",
    headers: { authorization: `Bearer ${await accessToken(account)}`, "content-type": "application/json" },
    body: JSON.stringify({
      message: { token, data, android: { priority: "HIGH", ttl: `${ttlSeconds}s` } },
    }),
  });
  // Status and FCM's error code only. Tokens and payloads are never logged.
  if (response.ok) console.log(`push ${data.type}: sent`);
  else console.error(`push ${data.type}: failed ${response.status} ${await errorCode(response)}`);
  return response.status !== 404;
}
