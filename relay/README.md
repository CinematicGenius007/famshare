# famshare relay

Cloudflare Worker and D1 database that pass encrypted messages between family phones. Routes and signing rules are in [ARCHITECTURE.md](../docs/ARCHITECTURE.md).

## Test

    npm install
    npm test
    npm run typecheck

## Deploy your own

1. `npx wrangler d1 create famshare`
2. `cp wrangler.example.jsonc wrangler.jsonc` and fill in your account and database ids. `wrangler.jsonc` is gitignored.
3. `npm run deploy`
4. `npx wrangler secret put FCM_SERVICE_ACCOUNT < /path/to/service-account.json`

Without the secret the relay works, but sends no push notifications.

The first phone to register creates the family, and no further families are accepted. Register your own phone right after deploying. Set the `ALLOW_NEW_FAMILIES` variable to `true` only if one relay should serve several families.
