# famshare architecture (v1)

A private app for one family. Each phone forwards OTPs from senders its owner picks, and can send short typed notes. Every phone both sends and receives.

Design: https://app.paper.design/file/01MAHT2DC29R7WQBQSDVCTQ2HJ/Pa1

## Flow

```mermaid
flowchart LR
  SMS[Bank SMS] -->|SMS_RECEIVED| A[Sender phone]
  A -->|encrypted copy per recipient| W[Cloudflare Worker and D1]
  W -->|high priority push| F[Firebase Cloud Messaging]
  F -->|wakes and delivers| B[Recipient phone]
  B -->|fetch if push missed| W
```

The relay and Firebase only ever see ciphertext.

## Android app (`app/`)

Kotlin, Jetpack Compose, one Gradle module, `minSdk 29`, application id `dev.famshare`.

| Package | Job |
|---|---|
| `sms` | Receiver, sender rule matching, code extraction. Hands off to WorkManager (expedited). |
| `crypto` | Key generation, encrypt, decrypt, sign. Uses Tink, with keys wrapped by Android Keystore. |
| `relay` | HTTP client for the Worker. Retries with backoff. |
| `push` | FCM service. Decrypts and shows a notification with a Copy action. |
| `data` | Rules, members, inbox and sent log, kept as JSON in app storage with backups off. |
| `core` | Pure Kotlin: signed strings, trust checks, sender matching, code extraction. |
| `ui` | Onboarding, Chats (with permission setup), threads, New chat, Sharing, Family. |

### Sender rules

- Match the sender header exactly, after removing the Indian DLT prefix and suffix (`VM-HDFCBK-T` becomes `HDFCBK`). A "contains" match would also match lookalike senders.
- Nothing is forwarded unless a rule matches and sharing is on.
- Forward the code and the message text, so the recipient can see what the code authorises.

### Phone ergonomics

- Draw edge to edge and apply window insets. Without this, text sits under the system bars.
- Primary actions and navigation sit in the bottom third of the screen.
- Touch targets are at least 48 dp.
- Layouts are designed at 360 x 800 dp and scroll when text is scaled up.
- Dark theme is not designed yet.

## Relay (`relay/`)

A Cloudflare Worker with its own D1 database, `famshare`.

| Route | Job |
|---|---|
| `POST /families` | Create a family and register the first device. |
| `POST /invites` | Create a one-time invite. |
| `POST /join` | Register a new device with an invite. |
| `GET /members` | List devices and public keys. |
| `PUT /push-token` | Update the FCM token. |
| `POST /messages` | Accept one ciphertext per recipient and send the push. |
| `GET /messages` | Fetch undelivered messages. |
| `DELETE /messages/:id` | Acknowledge delivery. |
| `GET /me` | A device's own status and roster. The only signed route open before approval. |
| `GET /joins` | Phones waiting for this device to approve them. |
| `POST /joins/:id/approve`, `/reject` | Answer a join request. Only the inviter can. |
| `DELETE /members/:id` | Remove a member and their undelivered messages. |

OTP messages expire after 10 minutes and notes after 7 days.

### Signing

Devices sign with ECDSA P-256 (`SHA256withECDSA`, DER, base64). Public keys are base64 X.509 SubjectPublicKeyInfo. Every request after joining carries `x-device`, `x-time` (ms), `x-nonce` and `x-signature`. Requests more than 5 minutes off, or with a repeated nonce, are refused. Each signed string is its fields joined by newlines:

| Signed by | Fields |
|---|---|
| Every request | `famshare-request-v1`, method, path and query, time, nonce, SHA-256 hex of the body |
| Inviter, on approval | `famshare-member-v1`, family id, device id, signing key, encryption key |
| Inviter, on approval | `famshare-roster-v1`, family id, new device id, roster |
| Sender, per recipient | `famshare-message-v1`, sender id, recipient id, kind, ciphertext |

The roster is the inviter's list of members it trusts, so a new phone does not have to trust the relay for it. The app, not the relay, verifies these signatures before encrypting to a member or showing a message.

## Pairing

```mermaid
sequenceDiagram
  participant A as Existing phone
  participant W as Relay
  participant B as New phone
  A->>W: create invite (signed)
  W-->>A: one-time token, 5 minutes
  A->>B: QR shown in person (relay URL, token, secret, A key fingerprint)
  B->>W: join with token, B public keys and proof
  W-->>B: member keys, checked against the fingerprint
  W-->>A: push "a phone wants to join"
  Note over A,B: both show the same three words
  A->>W: signature over B keys, after the user confirms
  W-->>B: accepted
```

A new phone joins only after someone on an existing phone confirms that the words match. The words are derived from both phones' public keys. Because three words are short enough to brute force, B also sends an HMAC of its keys under the secret in the QR code. The relay never sees the secret, so A drops any join request whose HMAC does not match.

## Storage limits

D1 has no setting that caps a database's size, so the Worker enforces limits itself. The hard ceiling is 500 MB per database on the Free plan and 10 GB on Workers Paid.

| Limit | Value |
|---|---|
| Ciphertext per message | 4 KB |
| Undelivered messages per device | 100, oldest dropped first |
| Devices per family | 20 |
| Invites open per family | 3 |
| New families | Off after the first, unless `ALLOW_NEW_FAMILIES` is set |

Messages are deleted on acknowledgement. A cron trigger deletes expired messages, invites and unanswered join requests every 10 minutes. The Worker refuses new messages if the database passes 50 MB.

## Security

- **Pairing:** see below. The relay cannot add a member by itself.
- **Visibility:** the Codes thread shows every forwarded code, and one switch stops all forwarding.
- **Removal:** removing a member stops encryption to that device immediately.
- **Logs:** neither the app nor the Worker logs message text, codes, sender names or tokens. The app keeps its last few hundred events on the phone (Family, then Activity log). The Worker logs each push result, visible with `npx wrangler tail`.

A forwarded bank OTP can authorise a payment. Anyone holding an unlocked family phone can read it, so the app shows codes only on a phone with a screen lock.

## Self-hosting

Each family runs its own Worker, D1 database and Firebase project. `google-services.json`, the FCM service account and Cloudflare ids stay out of the repo.

## Limits

- SMS only. RCS is out of scope.
- Play Protect blocks installing from a chat or file manager. Install with `adb`, or pause Play Protect during install.
- Android may require "Allow restricted settings" before SMS access can be granted.
- Some phone makers delay background work. Setup asks for a battery exemption.

## Testing

| What | How |
|---|---|
| Relay routes and signatures | `npm test` in `relay/` |
| Trust, sender matching, code extraction | `./gradlew testDebugUnitTest` |
| Pairing, encryption, send, remove on a device | `npm run dev` in `relay/`, then `./gradlew connectedDebugAndroidTest` with an emulator. Needs an empty local database. |

Push delivery, QR scanning and real SMS need two real phones.
