# Prova AI — Implementation Plan (POC)

Work queue for the agent. Rules are in `CLAUDE.md`. Design is `docs/design.md`.
Take the first `todo` milestone you can start (see `CLAUDE.md`).
Statuses: `todo` · `in-progress` · `blocked` · `done`.
Milestones marked **[human checkpoint]** are done by the human; the agent skips them, and
skips milestones that depend on an unfinished one.

---

## M0 — Human prerequisites **[human checkpoint]** · status: `todo`
Done by the human, not the agent.
- [ ] Check PixelAPI docs in your account and note in `docs/design.md` §5.3: submit
      endpoint, job-status path, request format (multipart or JSON), response format,
      error codes, price per try-on.
- [ ] Save 2–3 real request/response examples (no key in them) in
      `docs/pixelapi-examples/`.
- [ ] Optional: set a low spending cap on the PixelAPI key.

## M1 — Project skeleton · status: `done`
- [x] Gradle wrapper, version catalog, Kotlin, Compose, Hilt, minSdk 26, current stable
      AGP compatible with JDK 17.
- [x] Modules from design §4.2 created (empty where needed) with correct dependencies.
- [x] detekt and Android Lint configured; `./gradlew check` runs both.
- [x] `:app` launches to an empty screen on the emulator (`./gradlew installDebug` +
      `adb shell am start`).
- [x] `scripts/verify.sh` passes.

## M2 — Try-on API, fake provider, contract tests · status: `done`
- [x] `:tryon:api` with the types from design §5.1 (no Android dependencies).
- [x] Shared contract test suite in `:tryon:api` test fixtures covering: success, sync
      and async completion, invalid person image, invalid garment image, unsupported
      category, blocked content, auth failure, rate limit, timeout, offline.
- [x] `:tryon:provider-fake` passes the contract suite.
- [x] `scripts/verify.sh` passes.

## M3 — Try-on engine · status: `done`
- [x] `ProviderRegistry` (Hilt multibindings) and `ProviderRouter` with capability
      filtering, selected provider and fallback rules from design §5.2.
- [x] Retry/backoff/timeout policy; never falls back on `CONTENT_BLOCKED`,
      invalid input or `AUTH_FAILED`.
- [x] Unit tests for every routing and fallback rule, using fake providers.
- [x] `scripts/verify.sh` passes.

## M4 — Local storage and security · status: `done`
- [x] `:core:security`: Keystore-backed `SecretStore` and encrypted image store.
- [x] `:core:data`: Room entities and DAOs for PersonPhoto, Garment, TryOnJob
      (design §4.3), repositories.
- [x] `dataExtractionRules` exclude all app data from backup and device transfer.
- [x] "Delete all my data" use case wipes images, database and keys (tested).
- [x] `scripts/verify.sh` passes.

## M5 — PixelAPI adapter · status: `todo` · depends on M0
- [ ] `:tryon:provider-pixelapi` implements `TryOnProvider` per the verified API in
      design §5.3.
- [ ] Passes the contract suite using MockWebServer with fixtures from
      `docs/pixelapi-examples/`.
- [ ] `smokeTest` task that calls the real API only when `PIXELAPI_KEY` is set
      (skipped otherwise, never run by the agent).
- [ ] `scripts/verify.sh` passes.

## M6 — Background try-on job · status: `done`
- [x] `TryOnWorker` (WorkManager): submit → save handle → poll → download → encrypt →
      store → local notification (design §4.6, §5.5).
- [x] Resumes polling from the saved handle after a restart; never submits twice
      (tested with WorkManager test utilities and the fake provider).
- [x] EXIF stripping and resizing before upload (tested).
- [x] `scripts/verify.sh` passes.

## M7 — UI mockups **[human checkpoint]** · status: `todo`
- [ ] Mockups for onboarding (with API key entry), capture, wardrobe, try-on progress,
      result, settings saved in `docs/ui/` (PNG), approved by the human.

## M8 — Theme and component library · status: `todo` · depends on M7
- [ ] `:core:ui` Material 3 theme (light + dark), type scale, spacing scale, shapes
      (design §12.2).
- [ ] Components: buttons, garment tile, photo card, empty state, error banner,
      before/after slider, capture overlay, progress card. Each with previews.
- [ ] Roborazzi screenshot tests for every preview, with a `verifyRoborazziDebug` task
      (`scripts/verify.sh` picks it up automatically).
- [ ] `scripts/verify.sh` passes.

## M9 — Screens · status: `todo` · depends on M7, M8
One commit per screen, each matching its mockup and with the previews required by
`CLAUDE.md`.
- [ ] Onboarding + consent + API key entry with `verifyCredentials`.
- [ ] Capture "Me" (CameraX + ML Kit pose check + hints).
- [ ] Capture garment (segmentation, category, share intent).
- [ ] Wardrobe and "Me" photos.
- [ ] Try-on progress and result (before/after, save to gallery, share).
- [ ] History and Settings (provider, keys, storage used, delete all).
- [ ] `scripts/verify.sh` passes.

## M10 — End-to-end check **[human checkpoint]** · status: `todo` · depends on M5, M9
- [ ] Agent: instrumented end-to-end test on the emulator with the fake provider
      (capture from test images → try on → result in history).
- [ ] Human: real PixelAPI smoke test, camera flow on a real phone, judge result
      quality on ~20 photo pairs.

---

## Later (out of POC scope)
- Top + bottom combinations (design §5.5).
- Second provider adapter and fallback in Settings.
- Proxy for a public launch (design §7.3, §10).
- Move to detekt 2.x when it is stable: detekt 1.23.8 parses code with Kotlin 2.0.21,
  so Kotlin 2.2+ syntax (context parameters, guard conditions, `$$` strings) may not be
  analyzed correctly. Avoid that syntax until then. (Found in M1.)
- Gradle 10 deprecation warnings from third-party plugins (detekt 1.23.8:
  `ReportingExtension.file`, `Configuration.setVisible`). Resolved by the detekt upgrade.
- `scripts/verify.sh` runs `check` but never packages an APK (`assembleDebug`, R8 on
  release). Human decision: add `assembleDebug` (and maybe `assembleRelease`) to it;
  the agent may not edit that file. (M1 review.)
- Robolectric tests run on SDK 35: Robolectric needs Java 21 for SDK 36+, and the
  toolchain is JDK 17. Move the toolchain to JDK 21 to test against the target SDK. (M3.)
- Engine: per-provider polling timing (`PollingPolicy` is global; §5.2 says "the
  adapter's timeout"), and an overall deadline across restarts (each resume gets a fresh
  90 s). (M3 review.)
- Engine: record "already fell back" in `SavedJob`. Today "primary" is read from the
  route at resume time, so if the user swaps selected and fallback between a fallback
  and a restart, the resumed job could fall back to the provider already charged. Rare
  and preference-driven. (M3 review.)
- Storage: if the Keystore master key is lost (rare; some OEM devices after a lock-screen
  change) while keysets remain, every decrypt fails until "Delete all my data". Detect
  this and offer a reset with a clear message. (M4 review.)
- Worker: on-device input/output safety checks and the AI-generated marker (design
  §5.5 steps 2 and 5, §7.4) need the `:core:ml` classifiers; not built yet, so the
  worker does not run them. Must exist before testers outside the team. (M6.)
- Worker: expedited work ("expedited where allowed", §4.6) with a foreground
  notification for Android 11 and lower. (M6.)
- Worker: input limits per provider (today the strictest `maxInputBytes` of the usable
  providers and a fixed 2048 px long side). (M6.)
- M5: check whether PixelAPI honours an idempotency key. If not, a process death right
  after PixelAPI accepts a job (before its handle is saved) can lead to a second charge.
  (M6 review.)
- Worker: a job that keeps coming back `Interrupted` (offline while polling) retries
  without limit (WorkManager backoff up to 5 h). Add a cap together with the
  cross-restart deadline above. (M6 review.)
- `KeyedProviderAvailability` (in `:app`) hard-codes the fake provider as keyless; a
  `requiresApiKey` capability would be cleaner. (M6 review.)
