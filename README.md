# famshare

Private family app: forward chosen OTPs and info between family Android phones.
Messages are encrypted on the sending phone. The relay only ever holds ciphertext. See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

| Folder | What |
|---|---|
| `app/` | Android app, Kotlin and Compose, Android 10 or newer |
| `relay/` | Cloudflare Worker and D1 |
| `site/` | Website |

## Run it for your family

Each family runs its own relay. You need Node, JDK 17, the Android SDK, a Cloudflare account and a Firebase project.

1. **Firebase.** Add an Android app with package `dev.famshare`. Put its `google-services.json` in `app/`. Create a service account key and keep it outside the repo.
2. **Relay.** In `relay/`:
   ```sh
   npm install
   cp wrangler.example.jsonc wrangler.jsonc
   npx wrangler d1 create famshare      # copy the id into wrangler.jsonc
   npx wrangler secret put FCM_SERVICE_ACCOUNT < /path/to/service-account.json
   npm run deploy
   ```
3. **App.** Optionally add `famshare.relayUrl=https://your-worker-address` to `local.properties`, then:
   ```sh
   ./gradlew assembleRelease
   adb install -r app/build/outputs/apk/release/app-release.apk
   ```
4. **First phone.** Choose "Start a new family". Do this right after deploying: the first phone to register owns the relay.
5. **Other phones.** On the first phone choose Family, then "Add a phone". On the new phone choose "Scan a family code". Confirm only if both show the same three words.
6. **On each sending phone.** Allow the permissions on the Inbox screen, then add senders under Sharing.

If Android refuses SMS access, open the app's system settings page and choose "Allow restricted settings".

Contact: famshare@cinematicgenius007.com

Website: https://famshare.cinematicgenius007.com/

## License

[Apache 2.0](LICENSE). Read the warnings on the website before using it, and see [CONTRIBUTING.md](CONTRIBUTING.md).
