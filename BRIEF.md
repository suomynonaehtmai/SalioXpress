# SalioXpress — build brief

You are building **SalioXpress**, a tiny, free, ad-free Android app whose only
job is to forward incoming payment SMS (M-Pesa and Kenyan bank credit alerts)
to the Salio Kenya web app (https://saliokenya.com), where they are parsed,
matched to customers and recorded automatically. This brief is the complete
spec — the server side already exists and must not be changed.

Work in this folder. When done, push to GitHub as described in §7 and report
back per §9.

---

## 1. Identity & constraints

- App name: **SalioXpress** · package: `com.saliokenya.salioxpress`
- Language: **Kotlin**, single module, single Activity. Jetpack Compose or
  classic Views — your choice, whichever keeps it smaller.
- `minSdk 24`, `targetSdk` = latest stable.
- Dependencies: keep minimal. OkHttp (or HttpURLConnection), WorkManager,
  and nothing else of substance. **No Firebase, no analytics, no crash SDKs,
  no ads.** Target release APK **under ~3 MB**.
- The app must never read, store or forward SMS that don't match the sender
  filter (§4). Privacy is a selling point.

## 2. Server contract (already live — do not change, do not re-implement)

Endpoint: `POST https://saliokenya.com/api_inbound.php`

Auth (any one of):
- Header `X-Api-Key: <key>`  ← use this one
- Header `Authorization: Bearer <key>`
- Query `?key=<key>`

The key is a 48-char lowercase hex string the user copies from
saliokenya.com → Import → Automatic import.

Body (any one of):
- JSON: `{"message": "<full SMS text>"}`  ← use this one
- Form field `message` (also accepted: `text`, `body`, `sms`)
- Raw text body

Responses:
- `200 {"ok":true,"payments":1,"saved":1,"duplicates":0,"ignored":0}` — done.
  `payments:0/ignored:1` means the SMS wasn't a received-money message; that
  is SUCCESS (server ignores airtime, sent money, OTPs) — do not retry.
- `401 {"error":"Invalid or missing API key"}` — key wrong/revoked. Do NOT
  retry; surface "Check your API key in Salio Kenya" in the app status.
- `403` — account suspended. Do NOT retry; surface it.
- Anything else (5xx, timeout, no network) — RETRY LATER (§5). The server
  deduplicates by M-Pesa receipt code, so re-sending the same SMS is always
  safe.

Test with:
```
curl -X POST https://saliokenya.com/api_inbound.php \
  -H "X-Api-Key: <key>" -H "Content-Type: application/json" \
  -d '{"message":"QGH4X8B2QQ Confirmed. You have received Ksh100.00 from TEST USER 254712345678 on 8/7/26 at 10:30 AM."}'
```

## 3. What the app does

1. User pastes the **API key** (webhook URL field prefilled with
   `https://saliokenya.com/api_inbound.php`, editable for future
   self-hosters). A **"Send test"** button POSTs a clearly-marked test
   message and shows the raw server verdict.
2. A master **on/off toggle**. When on: a `BroadcastReceiver` for
   `SMS_RECEIVED` inspects each incoming SMS.
3. If the **sender matches the filter list** (§4), the full SMS text
   (multipart segments reassembled, in order) is queued and forwarded (§5).
4. A status card shows: toggle state, last forwarded time + total count, and
   a local log of the last 20 forwards (sender, first ~40 chars, server
   result). Log lives in app-private storage only.

## 4. Sender filter

Case-insensitive "contains" match on the SMS sender ID. Pre-loaded defaults
(user can add/remove in the UI):

```
MPESA, KCB, EQUITY, CO-OPBANK, COOP, NCBA, ABSA, DTB, FAMILY BANK,
STANBIC, I&M, SIDIAN, HFC, KWFT, POSTBANK, GTBANK, PRIME BANK
```

Everything else is dropped without being read further, logged, or stored.

## 5. Delivery & retry

- Each matching SMS becomes a **WorkManager** `OneTimeWorkRequest`
  (constraint: network connected; exponential backoff). This survives
  reboots and Doze, and replays automatically when the phone comes online.
- 200 → work succeeds (even when `ignored:1`). 401/403 → work fails
  permanently + status flag set. Other/network → `Result.retry()`.
- Ask the user to exempt the app from battery optimisation
  (`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` flow) with a one-line
  explanation, and request `POST_NOTIFICATIONS` on API 33+ for a low-key
  "forwarding paused — check API key" notification on permanent failure.
- Runtime permission: `RECEIVE_SMS` only (NOT `READ_SMS`), requested with a
  plain-language explanation screen before the system dialog.

## 6. UI (one screen is enough)

Order: status card → API key + URL fields with Save → Send test → sender
filter list → recent log. Style: clean, white, deep-green accent
(#075c26 / #0a7d33 — Salio Kenya's palette), app icon = simple "SX" or
paper-plane glyph on green. No onboarding carousel, no login — the API key
IS the pairing.

## 7. GitHub & release pipeline (this exact contract matters)

The Salio Kenya website will link directly to the APK, so naming is a
contract:

1. Repo: **`suomynonaehtmai/SalioXpress`** (public). Create it with the
   GitHub credentials already stored in this machine's git credential
   manager (`git credential fill` has a token; create the repo via the
   GitHub API like the SalioKenya repo was, or `git push` after creating).
2. Include a README (what it is, privacy promise, install steps, link to
   https://saliokenya.com) and an F-Droid-friendly MIT or GPL-3.0 license.
3. **GitHub Actions** workflow (`.github/workflows/release.yml`): on tag
   push `v*` → build **signed release APK** → create a GitHub Release with
   the APK attached under the FIXED asset name **`SalioXpress.apk`** (plus a
   versioned copy `SalioXpress-v1.0.0.apk` if you like). The stable URL
   `https://github.com/suomynonaehtmai/SalioXpress/releases/latest/download/SalioXpress.apk`
   must always serve the newest build — the website depends on it.
4. Signing: generate a keystore locally
   (`keytool -genkeypair -v -keystore salioxpress.jks -alias salioxpress -keyalg RSA -keysize 2048 -validity 10000`),
   NEVER commit it, and store it in repo secrets as `KEYSTORE_BASE64`,
   `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` (walk the user through
   `gh secret set` or the web UI; base64 via
   `base64 -w0 salioxpress.jks`). Tell the user to keep `salioxpress.jks`
   backed up — losing it means users must uninstall/reinstall on updates.
5. `versionName 1.0.0`, `versionCode 1`. Tag `v1.0.0` when the acceptance
   tests below pass, and confirm the Release asset URL responds 200.

## 8. Acceptance tests (do these before calling it done)

- [ ] Fresh install on a real phone → permission flow → paste key → Send
      test → the payment appears at saliokenya.com → Transactions (the test
      message uses a fake receipt code, so it shows once and dedups after).
- [ ] Real M-Pesa SMS arrives → appears in Transactions within seconds.
- [ ] Non-payment SMS (e.g. OTP from another sender) → nothing sent at all;
      M-Pesa airtime/sent-money SMS → sent, server responds `ignored`, app
      logs it as "ignored", no retry loop.
- [ ] Airplane mode → receive SMS (via another SIM/emulator) → back online →
      queued message delivers.
- [ ] Wrong API key → single 401, app shows "check your API key", no retries.
- [ ] Reboot phone → toggle still on, forwarding still works.

## 9. Report back

When finished, give the user this summary to carry back to the other Claude
session (web side), which will add the download button, Android detection
and QR pairing to saliokenya.com:

- Repo URL and confirmation it's public
- Confirmation that `releases/latest/download/SalioXpress.apk` returns the
  signed APK (HTTP 200)
- The `versionName` released
- Any deviation from this brief (especially the JSON body or asset name)
