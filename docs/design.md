# Prova AI — High-Level Design

> Android app for virtual try-on: a user takes a photo of themself and a photo of a
> garment, and the app generates a realistic image of the user wearing that garment.

- **Status:** Draft v0.3. v1 is a **proof of concept (POC)**: local-first, no Prova
  backend, all data stays on the device, the PixelAPI key is entered in the app's
  settings, and try-on generation goes through a pluggable provider (PixelAPI by default).
- **Date:** 2026-12-01
- **Scope:** Product scope, app architecture, main components, data flow, key risks.
  Detailed UI mockups and model training plans are out of scope for this document.

---

## 1. Goals and Non-Goals

### Goals (v1)
1. Let a user see how a garment looks on **their own body** from two photos: one of the
   person and one of the garment.
2. Produce a result that keeps the person's identity, pose, body shape and skin tone, and
   keeps the garment's color, pattern, logos and texture.
3. **Local-first:** photos, garments, results and history are stored **only on the
   device**. There is no Prova server, no account and no cloud sync.
4. **Pluggable generation:** use the existing **PixelAPI** subscription, behind a generic
   provider interface so other providers can be added as separate modules.
5. Treat body photos as **sensitive personal data**: explicit consent, encryption at rest,
   deletion in one tap.
6. Support the common garment categories: **tops, bottoms, dresses/full-body, outerwear**.

### Non-Goals (v1)
- A Prova backend, user accounts, cloud backup or cross-device sync.
- Fully offline generation. Diffusion try-on models are too heavy for most phones, so
  generation still needs a network call to the provider (§3.2).
- Exact size or fit prediction ("will a size M fit me?").
- Real-time AR / live video try-on.
- Shoes, accessories, jewelry, glasses, hats.
- A public Play Store launch with a shared API key (see §7.3 and §10).

---

## 2. Core User Flows

### 2.1 Onboarding
1. Explain what the app does, and say plainly that photos are stored only on the
   phone and sent to the try-on provider only when the user taps "Try on".
2. Ask for explicit consent to process body images. Confirm the user is an adult.
3. **Provider setup:** the user picks a provider (PixelAPI is preselected) and pastes
   their API key. The app checks the key with a lightweight test call and stores it
   encrypted (§7.3).

No sign-in is needed.

### 2.2 Capture "Me" (person photo)
1. Camera screen with a **body outline overlay** and live hints ("step back", "full body
   in frame", "face the camera", "more light").
2. On-device pose detection checks that the photo is usable before the shutter is
   enabled.
3. The user can save several "Me" photos and pick a default.
4. Importing from the gallery is allowed, with the same quality check.

### 2.3 Capture garment
1. Supported sources: a garment laid flat or on a hanger (best quality), a garment worn
   by someone else (store photo), or a screenshot shared from a shopping app or browser
   (Android share intent).
2. On-device segmentation removes the background; the user can adjust the cutout.
3. The app auto-detects the **category**; the user can correct it.
4. The garment is saved to the local **Wardrobe**.

### 2.4 Try on
1. Pick a "Me" photo and one garment (v1), or a top + bottom combination (v1.1).
2. Tap **Try on**. The request runs in the background; the user can leave the screen.
3. A **local notification** says when the result is ready.
4. On the result screen: before/after slider, zoom, save to the phone's gallery, share,
   mark as favorite, "try another garment".
5. History of past try-ons, grouped by garment and by "Me" photo.

### 2.5 Settings
- Provider choice and API keys (add, test, remove).
- Fallback provider (optional, only if a second key is set up).
- Storage used, and **"Delete all my data"**, which wipes photos, results, the database
  and keys.

---

## 3. Architecture

```
┌──────────────────────────── Android App (everything) ───────────────────────────┐
│                                                                                 │
│  UI (Jetpack Compose)                                                           │
│   Onboarding · Capture · Wardrobe · Try-on · Result · History · Settings        │
│                                │                                                │
│  Domain (use cases)            ▼                                                │
│   CapturePersonPhoto · AddGarment · StartTryOn · DeleteAllData                  │
│                                │                                                │
│  ┌──────────── On-device ML ───┴───┐   ┌──────── Try-on layer ───────────────┐  │
│  │ Pose detection (ML Kit)         │   │ TryOnWorker (WorkManager)           │  │
│  │ Subject segmentation (ML Kit)   │   │   → ProviderRouter                  │  │
│  │ Garment classifier (LiteRT)     │   │   → TryOnProvider (interface)       │  │
│  │ Safety classifier (LiteRT)      │   │       ├─ PixelApiProvider (default) │  │
│  └─────────────────────────────────┘   │       └─ other adapters (modules)   │  │
│                                        └───────────────┬─────────────────────┘  │
│  Local data                                            │                        │
│   Room DB · encrypted image store · encrypted key store (Keystore)              │
└────────────────────────────────────────────────────────┼────────────────────────┘
                                                         │ HTTPS: only the two input
                                                         │ images, only on "Try on"
                                                         ▼
                                       PixelAPI (default) · other providers
```

### 3.1 Why local-first for v1
- **Faster to build:** no server to write, host, secure or pay for.
- **Privacy:** body photos stay on the phone, apart from the one call to the provider
  that generates the image.
- **Cost:** the only running cost is the existing PixelAPI subscription.

### 3.2 What still leaves the device
Good virtual try-on needs diffusion models that run on datacenter GPUs, so the generation
step can't run on the phone yet. When the user taps "Try on", the app sends **the person
photo and the garment photo** directly to the selected provider over HTTPS and downloads
the result. Nothing else is sent: no account data, no analytics with images, no history.
The onboarding copy and privacy policy must say this clearly.

---

## 4. Android App Design

### 4.1 Tech stack
| Concern | Choice |
|---|---|
| Language | Kotlin |
| UI | Jetpack Compose, Material 3 |
| Architecture | MVVM + Clean Architecture (UI → ViewModel → UseCase → Repository) |
| DI | Hilt (adapters registered with multibindings) |
| Async | Coroutines + Flow |
| Camera | CameraX |
| On-device ML | ML Kit (Pose Detection, Subject Segmentation), LiteRT for custom classifiers |
| Local DB | Room |
| Image storage | App-private files, encrypted (Tink / Jetpack Security) |
| Secrets | Android Keystore-backed encryption for provider API keys |
| Networking | OkHttp + Retrofit (used only by provider adapters) |
| Background work | WorkManager (long-running try-on jobs, retries) |
| Notifications | Local notifications (no FCM) |
| Image loading | Coil |
| Min SDK | 26 (Android 8.0) |

### 4.2 Module layout
```
:app                       – navigation, DI setup, entry point
:core:ui                   – design system, shared composables
:core:data                 – Room, encrypted image store, repositories
:core:ml                   – wrappers around on-device models
:core:security             – Keystore, encryption, secret store
:tryon:api                 – TryOnProvider interface + generic types (no vendor code)
:tryon:engine              – ProviderRouter, TryOnWorker, retries, fallback
:tryon:provider-pixelapi   – PixelAPI adapter (default)
:tryon:provider-<vendor>   – future adapters, one module each
:tryon:provider-fake       – deterministic fake for tests and UI development
:feature:onboarding
:feature:capture
:feature:wardrobe
:feature:tryon
:feature:settings
```
Feature modules depend only on `:tryon:api`. Only `:app` knows which provider modules
are included in a build.

### 4.3 Main domain model
```kotlin
data class PersonPhoto(
    val id: String,
    val file: LocalImage,            // encrypted file in app-private storage
    val poseQuality: QualityScore,
    val createdAt: Instant,
)

data class Garment(
    val id: String,
    val original: LocalImage,
    val cutout: LocalImage,          // background removed
    val category: GarmentCategory,   // TOP, BOTTOM, DRESS, OUTERWEAR
    val sourceType: SourceType,      // FLAT_LAY, HANGER, WORN, SCREENSHOT
    val tags: List<String>,
    val createdAt: Instant,          // added in M4: wardrobe is sorted newest first
)

data class TryOnJob(
    val id: String,
    val personPhotoId: String,
    val garmentIds: List<String>,
    val providerId: String?,         // which adapter produced the result
    val providerJobHandle: String?,  // opaque, used to resume polling after app restart
    val status: JobStatus,           // QUEUED, RUNNING, SUCCEEDED, FAILED, BLOCKED
    val result: LocalImage?,
    val error: TryOnError?,
    val costUnits: Double?,          // credits reported by the provider, if any
    val createdAt: Instant,
)
```

### 4.4 Photo quality gate (on device)
- **Person photo:** one person only; full body visible (shoulders to knees at least for
  tops; to ankles for bottoms and dresses); roughly front-facing pose; ≥ 768 px on the
  short side; brightness and blur thresholds.
- **Garment photo:** one dominant object after segmentation; the garment fills ≥ 40% of
  the frame; little occlusion.

Each failed check maps to a specific hint, so the user can fix the photo before any
credit is spent.

### 4.5 Local storage
- **Images** (person photos, garment originals and cutouts, results) are saved in
  app-private storage, encrypted with a key from Android Keystore. They are not visible
  to other apps or in the phone's gallery unless the user taps "Save to gallery".
- **Metadata** (wardrobe, jobs, history) is in Room.
- **Backups:** app data is excluded from Android cloud backup and device-to-device
  transfer (`dataExtractionRules`), so photos never reach Google Drive without the user
  knowing. Users can still export results to the gallery.
- **Storage budget:** results are stored as JPEG/WebP at display resolution; a settings
  screen shows space used and lets users delete old results in bulk.

**Decisions made while implementing storage (M4):**
- The encrypted image store lives in `:core:security` (as `docs/plan.md` M4 says);
  `:core:data` holds Room, the repositories and "Delete all my data".
- Keys: Tink keysets in private SharedPreferences, always encrypted with an AES-GCM
  master key in the Android Keystore. The app manages the keysets itself instead of
  using Tink's `AndroidKeysetManager`, because that class silently writes and reads
  keysets in the clear when the Keystore fails; here any Keystore error fails the
  operation and a keyset not encrypted with the master key is rejected (tested on the
  emulator). API keys: AEAD (AES-256-GCM) with the secret's name as associated data.
  Images: streaming AEAD (AES-256-GCM-HKDF, 4 KB segments) with the image id as
  associated data, one file per image in `noBackupFilesDir/images`, written to a
  `.partial` file, synced to disk and renamed, so a crash never leaves a truncated image
  under a real id; partial files left by a killed process are swept after an hour.
- Errors from the image store never contain file paths (CLAUDE.md).
- Image ids are UUIDs (checked), so a stored id can never point outside the image folder.
- Room holds metadata only (ids, categories, tags, job state), not encrypted itself;
  images are only referenced by id. Job rows keep their history when the photo or
  garment is deleted. Schema is exported to `core/data/schemas`.
- "Delete all my data" wipes secrets, images, the database (including truncating its
  write-ahead log), then the keys. Once started it runs to the end even if the caller
  is cancelled; every step runs even if one fails (the first error is reported), and
  destroying the keys last makes any leftover file unreadable.

### 4.6 Background execution
- `TryOnWorker` (WorkManager, expedited where allowed, network constraint) runs submit →
  poll → download, so a 20–45 s generation survives the user leaving the app.
- The provider's job handle is saved in Room, so polling resumes after the app restarts
  instead of submitting again and spending credits twice.
- Offline: capture, wardrobe and history work offline. A try-on started offline waits in
  the queue and runs when the network is back.

**Decisions made while implementing the worker (M6):**
- `TryOnWorker` lives in `:tryon:engine` and only maps outcomes to WorkManager results;
  `TryOnJobRunner` does the work: skip finished jobs, build the request, run the engine
  with the saved handle, store the encrypted result, notify. Losing contact with a
  running job (`Interrupted`) returns `retry`, so WorkManager runs it again when the
  network is back and the job resumes from its handle.
- One unique work item per job (`ExistingWorkPolicy.KEEP`), network required. Not
  expedited for now: expedited work on Android 11 and lower needs a foreground
  notification, which isn't needed for a POC (see Later).
- Inputs: the person photo and the garment **cutout**, decrypted, EXIF orientation
  applied to the pixels, longest side ≤ 2048 px, transparency flattened onto white,
  re-encoded as JPEG (which drops all EXIF) and kept under the strictest
  `maxInputBytes` of the usable providers, at most 4 MB **per image** (a request with
  two images can be about 8 MB; check against PixelAPI's limit in M5).
- The handle is saved even while the worker is being stopped. Only a process death in
  the instant between the provider accepting a job and the handle being saved can lead
  to a second submit; the job id is sent as the request id, which avoids a second
  charge **only if the provider supports idempotency keys** (unverified for PixelAPI).
- A job a provider already holds is never dropped: if its inputs were deleted meanwhile
  it is still polled (no fallback possible), and an unexpected error (e.g. storage
  full) retries it up to 5 runs in total. A job no provider holds yet fails with
  `UNKNOWN`. A **sync** provider's result that can't be stored is lost (there is no
  handle to fetch it again), although it was charged.
- Notifications are local and generic ("Your try-on is ready"), with private lock-screen
  visibility. On Android 13+ they need the POST_NOTIFICATIONS permission, which the UI
  asks for (M9).
- "Delete all my data" first cancels all try-on work (a `DataWipeHook` from the
  engine), then wipes. Cancelling is a signal: a worker already storing a result can
  finish a moment later, but its file is unreadable once the keys are destroyed. It
  also clears the settings (provider choices).
- Provider keys are stored under `SecretNames.providerApiKey(id)`; a provider is "set
  up" when its key exists (the fake provider needs none). Provider choices live in
  `SettingsStore`.

---

## 5. Try-on Provider Layer (pluggable)

Generation sits behind one small interface, and each vendor is an **adapter** in its own
Gradle module (ports and adapters). Everything outside `:tryon:provider-*` uses only the
generic types below. Vendor details (URLs, auth, request format, status codes, polling)
live **only** in the adapter.

### 5.1 Generic contract (`:tryon:api`)
```kotlin
interface TryOnProvider {
    val id: ProviderId                        // "pixelapi", "pixelcut", "fashn", "fake"
    val displayName: String
    val capabilities: ProviderCapabilities

    /** Check that the API key works (used in onboarding and settings). */
    suspend fun verifyCredentials(): CredentialCheck

    /** Start a try-on. Sync providers may return a finished result right away. */
    suspend fun submit(request: TryOnRequest): SubmitResult

    /** Fetch the current state of a job started by this provider. */
    suspend fun status(handle: ProviderJobHandle): ProviderJobState

    suspend fun cancel(handle: ProviderJobHandle) {}
}

data class TryOnRequest(
    val requestId: String,                    // our job id, used as idempotency key
    val person: ImageInput,                   // local bytes; adapter picks encoding
    val garments: List<GarmentInput>,         // 1 in v1, top + bottom in v1.1
    val options: TryOnOptions,                // resolution, quality/speed preset, seed
)

data class GarmentInput(val image: ImageInput, val category: GarmentCategory)

data class ProviderCapabilities(
    val categories: Set<GarmentCategory>,
    val maxGarmentsPerCall: Int,
    val completion: CompletionMode,           // SYNC or POLL (no webhooks: no server)
    val maxInputBytes: Long,
    val maxOutputResolution: Int,
    val acceptsWornGarmentPhotos: Boolean,
)

sealed interface SubmitResult {
    data class Accepted(val handle: ProviderJobHandle) : SubmitResult
    data class Completed(val result: ImageOutput) : SubmitResult
}

sealed interface ProviderJobState {
    data object Pending : ProviderJobState
    data class Succeeded(val result: ImageOutput, val costUnits: Double?) : ProviderJobState
    data class Failed(val error: TryOnError) : ProviderJobState
}

/** Every adapter maps vendor errors onto this closed set. */
enum class TryOnError {
    INVALID_PERSON_IMAGE, INVALID_GARMENT_IMAGE, UNSUPPORTED_CATEGORY,
    CONTENT_BLOCKED, QUOTA_EXCEEDED, RATE_LIMITED, AUTH_FAILED,
    TIMEOUT, PROVIDER_UNAVAILABLE, NETWORK_OFFLINE, UNKNOWN,
}
```
Adapters receive their API key from a `SecretStore` interface, never from build config.

**Additions made while implementing `:tryon:api` (M2)** — the sketch above left these open:
- `TryOnException(error: TryOnError)`: `submit`/`status` throw it when a call fails
  (bad input, auth, network, rate limit). `ProviderJobState.Failed` is only for jobs
  that were accepted and failed later. Reason: `SubmitResult` has no failure case, and
  one error type keeps the engine's fallback rules in one place.
- `CredentialCheck` = `Valid` | `Invalid` (key rejected) | `Unverified(error)` (could
  not check: offline, provider down). Reason: onboarding must tell "wrong key" apart
  from "try again later".
- `SubmitResult.Completed` also carries `costUnits`, so sync providers can report
  credits like poll providers do.
- `ImageInput` / `ImageOutput` hold a private copy of the bytes, compare by content and
  print only MIME type and size, so image bytes never reach logs (§7.1).
- `ProviderCapabilities.supports(request)` is the capability filter the router uses.
- The contract suite (`TryOnProviderContractTest` in `:tryon:api` testFixtures) runs
  each `ContractScenario` against a backend the adapter's test sets up (fake or
  MockWebServer fixtures), and pins **where** each error surfaces: thrown from `submit`,
  thrown from `status` (the call failed; the job may still run, so the engine may retry
  the poll), or `Failed` (the job failed; final). Confusing these would make the engine
  give up on, or pay twice for, a job that is still running. It also checks the exact
  result image, what the backend received, resuming a job from a new adapter instance
  (as after an app restart), unparseable responses → `UNKNOWN`, the credential-check
  mapping, and that the API key never appears in error messages.

### 5.2 Routing and fallback (`:tryon:engine`, on device)
- **`ProviderRegistry`**: adapters register through Hilt multibindings. An adapter is
  usable only if it is included in the build **and** the user has set a working key.
- **`ProviderRouter`** picks the adapter for each job, using local settings (no remote
  config in v1):
  1. Filter by capability (category, number of garments).
  2. Use the user's selected provider (PixelAPI by default).
  3. **Fallback:** if a second provider is set up, retry with it on
     `PROVIDER_UNAVAILABLE`, `TIMEOUT` or `RATE_LIMITED`. Never fall back on
     `CONTENT_BLOCKED`, invalid input or `AUTH_FAILED`.
- **Resilience:** timeouts, exponential backoff with jitter, a per-provider concurrency
  limit, and the saved job handle so a retry never charges twice.
- **Polling:** backoff 2s → 4s → 8s, capped by the adapter's timeout (about 90 s for
  PixelAPI).

**Decisions made while implementing `:tryon:engine` (M3):**
- The router only ever uses the user's **selected** provider (PixelAPI by default) or
  their **fallback**. If the selected one can't handle the job (category, no key), the
  fallback runs it; another set-up provider is never picked silently, because each
  provider spends the user's own credits. With no usable choice the job fails with
  `UNSUPPORTED_CATEGORY` (chosen provider can't handle it), `AUTH_FAILED` (no key) or
  `PROVIDER_UNAVAILABLE` (chosen provider not in this build).
- Retries (3 attempts, 1 s → 2 s → 4 s … ≤ 10 s, ±20 % jitter): a **submit** is
  retried only on `RATE_LIMITED`, `PROVIDER_UNAVAILABLE` and `NETWORK_OFFLINE`, where
  the job surely didn't start. A submit `TIMEOUT` is **not** retried on the same
  provider, since the job may already be running and charged; it goes to the fallback
  as the rules above say.
- Once a provider has accepted a job, a failed **status** call never leads to a
  fallback (the job may still be running and charged): `RATE_LIMITED`,
  `PROVIDER_UNAVAILABLE` and `TIMEOUT` are polled through until the deadline; other
  errors (and saving the handle failing) end the attempt **and cancel the job**, so a
  `Failed` result never leaves a job of ours running. A caller's own timeout or
  cancellation propagates and never starts a fallback.
- A job still pending when the polling timeout hits is cancelled (best effort), then
  handled as `TIMEOUT` (and may fall back). That is the only way a running job leads to
  a fallback.
- Going offline while polling returns `EngineResult.Interrupted(job)`: no fallback, no
  cancel; the worker waits for the network and resumes from the saved job. `Failed`
  means no job of ours is still running, so a later retry is a new submit.
- After a restart, a job resumed on the **primary** may still fall back; a job resumed
  on the fallback (or on a provider no longer selected) may not, so one try-on never
  starts a third paid job. A saved job whose provider left the build fails with
  `PROVIDER_UNAVAILABLE` instead of starting another job.
- The engine stores nothing itself: it hands the job handle to the caller
  (`onAccepted`, which **replaces** the saved job, e.g. after a fallback) before
  polling, and accepts it back (`resumeFrom`) after a restart.
- **Needs human confirmation (product call):** if the selected provider has no key or
  can't handle the garment, the user's fallback runs the job instead (design §5.2 step 1
  filters such providers out first). The alternative is to fail and ask the user.
- An adapter exception that is not a `TryOnException` ends the job as `UNKNOWN` and is
  not logged (its message may hold a response body or key).
- The fake provider is wired into `:app` with `debugImplementation` only.

### 5.3 Default adapter: PixelAPI
The project already has a PixelAPI subscription, so `:tryon:provider-pixelapi` is the v1
default. What public sources say (**verify against the docs in your PixelAPI account
before building; the sources disagree in places**):
- Endpoint: `POST /v1/virtual-tryon`, authenticated with a Bearer token.
- Inputs: a person image and a garment image (examples show multipart file uploads,
  which suits a phone app with local files).
- Async: jobs reportedly take ~20–45 s and are polled through a job-status endpoint.
  The path is given as both `/v1/virtual-tryon/jobs/{id}` and `/v1/jobs/{id}`.
- Pricing: given as 50 credits ($0.05) per try-on in one source and ₹3 per image in
  another. Check the price under your plan.

The adapter only translates: `TryOnRequest` → PixelAPI request, PixelAPI status and
errors → `ProviderJobState` / `TryOnError`, and credit usage → `costUnits`.

### 5.4 Adding a new provider
1. Create `:tryon:provider-<vendor>` and implement `TryOnProvider`.
2. Declare its `capabilities` honestly so the router skips jobs it can't handle.
3. Make it pass the **shared contract test suite** (`:tryon:api` testFixtures): the same
   photo pairs, invalid inputs, blocked content, auth errors and timeouts against a mock
   HTTP server.
4. Add the module to `:app` and bind it into the registry. It then appears in Settings,
   where the user enters its key.

No changes are needed in feature modules, the database schema or the UI flow.
`TryOnJob` stores only `providerId` and `providerJobHandle` as opaque strings.

Candidate future adapters: Pixelcut, FASHN, Google Vertex AI Virtual Try-On, Photoroom,
and later an **on-device** adapter once mobile models are good enough.

### 5.5 Pipeline for one try-on (all on device except step 4)
1. Quality gate already passed at capture time (§4.4).
2. **Input safety check** with an on-device classifier: block nudity and images of
   minors before anything is sent.
3. **Prepare inputs**: decrypt, resize to the provider's limits, strip EXIF (location,
   device info), encode as the adapter needs.
4. **Call the provider** through the router: submit, then poll.
5. **Output check**: on-device safety classifier on the result; add C2PA metadata /
   an invisible watermark marking it as AI-generated.
6. Encrypt and store the result, update the job, show a local notification.

Multi-garment (top + bottom) in v1.1: if `maxGarmentsPerCall ≥ 2`, send one request.
Otherwise chain calls (bottom first, then top, using the first result as the new person
image).

---

## 6. Data Flow (single try-on)

```
User             App (UI + TryOnWorker)                          Provider (PixelAPI)
 │ capture Me     │                                                   │
 │───────────────►│ pose + quality check, encrypt + save locally      │
 │ capture garment│                                                   │
 │───────────────►│ segment + classify, encrypt + save locally        │
 │ tap Try on     │                                                   │
 │───────────────►│ safety check, resize, strip EXIF                  │
 │                │ POST /v1/virtual-tryon (2 images, Bearer key) ───►│
 │                │◄──────────────────────────────── job id ──────────│
 │  (can leave)   │ save job handle in Room                           │
 │                │ poll status with backoff ────────────────────────►│
 │                │◄──────────────────────────────── result image ────│
 │                │ output check, watermark, encrypt + save locally   │
 │◄─ notification │                                                   │
```

---

## 7. Privacy, Security and Safety

### 7.1 Data on the device
- Explicit consent before the first try-on; consent can be revoked in Settings, which
  also offers deleting everything.
- All images encrypted at rest in app-private storage; keys in Android Keystore.
- Excluded from cloud backup and device transfer.
- **"Delete all my data"** wipes images, the database and stored API keys right away.
- No analytics containing images or garment data. Crash reports (if any) must never
  include image bytes or API keys.

### 7.2 Data sent to the provider
- Only the two input images, only when the user taps "Try on", resized and with EXIF
  removed.
- Before shipping, review each provider's data terms: how long it keeps images, whether
  it trains on them, where it stores them. Name the provider in the onboarding copy,
  the privacy policy and Google Play's Data Safety form.

### 7.3 API key handling
With no backend, the provider key has to be on the device. For v1:
- **The user enters their own key** in onboarding/settings. It is stored encrypted with
  a Keystore-backed key and is only read by the adapter.
- **Never put a key inside the APK** (`BuildConfig`, resources, code). Keys inside an app
  can be extracted, and anyone with yours could spend your credits.
- **Decision:** v1 is a POC, so the key entered in app settings is enough. Set a low
  spending cap on the PixelAPI key if the app is shared with testers.
- **Before a public launch** where users don't bring their own key, add a thin proxy that
  holds the key and enforces quotas (§10, Phase 2). The provider interface stays the
  same; the proxy becomes one more adapter (`provider-prova-proxy`).

### 7.4 Abuse prevention (on device)
- On-device classifiers block nudity and images of minors, before upload and on results.
- Users confirm that "Me" photos are of themselves (planned: on-device face match
  between new "Me" photos and the first one).
- Results carry an AI-generated marker (C2PA metadata / invisible watermark).
- Limits: on-device checks can be bypassed by a modified app, which is acceptable for a
  personal app or closed beta. Server-side enforcement comes with the proxy.

### 7.5 Compliance
LGPD (Brazil), GDPR (EU), CCPA; Google Play's policies on AI-generated content and
sensitive data. Local-first storage makes most data-subject requests trivial (the data
is on the user's phone), but the provider is still a processor of the images it receives.

---

## 8. Non-Functional Requirements

| Area | Target |
|---|---|
| Latency | p50 ≤ 30 s, p90 ≤ 50 s from tap to result (single garment). Mostly provider time (PixelAPI reportedly 20–45 s), so try-on runs in the background with a notification |
| Reliability | A job survives app restarts and network drops without being charged twice |
| Cost | Provider price only (PixelAPI reportedly about $0.05 per try-on; confirm against your plan). Credits used per job shown in history |
| App size | ≤ 40 MB install (ML Kit models downloaded on demand) |
| Storage | ~1–2 MB per saved result; space used shown in Settings |
| Device support | Android 8.0+, mid-range devices (on-device checks < 300 ms) |
| Quality | Internal benchmark set: garment fidelity, identity preservation, artifact rate; plus 👍/👎 on each result, stored locally |

---

## 9. Key Decisions and Alternatives

| Decision | Chosen (v1) | Alternatives considered |
|---|---|---|
| Backend | **None.** Everything on the device | Own backend (needed later for a public launch with a shared key, quotas and server-side safety) |
| Storage | Encrypted app-private storage + Room | Cloud storage / sync (more privacy risk, needs accounts) |
| Where generation runs | External provider, called directly from the app | On-device (not good enough or fast enough yet) |
| Provider | **PixelAPI** (existing subscription) behind the generic `TryOnProvider` interface | Using one vendor's SDK directly in feature code (faster at first, costly to change) |
| API key | User-entered, encrypted with Keystore | Key built into the APK (extractable; rejected) |
| Provider modularity | One Gradle module per adapter, Hilt multibindings, shared contract tests | A single class with `when(provider)` branches |
| Job completion | WorkManager + polling + local notification | Webhooks / push (need a server) |

---

## 10. Roadmap

**Phase 0 — Proof of concept (2–4 weeks)**
- `:tryon:api`, `:tryon:engine`, `PixelApiProvider`, `FakeProvider` and the contract
  tests.
- Minimal app: capture both photos, try on, show and store the result locally.
- Run PixelAPI on ~200 person/garment pairs to measure quality, latency and cost.

**Phase 1 — Local-first MVP (≈2–3 months)**
- Onboarding, consent and key setup; capture guidance; wardrobe; single-garment try-on;
  history; settings with delete-all.
- Encrypted storage, backup exclusion, on-device safety checks, background jobs.
- Closed beta (testers use their own key or a capped key).

**Phase 2 — Ready for a public launch**
- Thin proxy that holds the API key, enforces quotas and runs server-side safety
  checks, added as one more adapter. Photos still stored only on the device.
- Top + bottom combinations, share from shopping apps, a second provider as fallback.

**Phase 3**
- Optional, opt-in encrypted backup/sync.
- Size/fit suggestions, retailer catalogs.
- On-device generation adapter when mobile models are good enough.

---

## 11. Risks and Open Questions

| Risk / question | Mitigation / next step |
|---|---|
| API key on the device can be extracted or misused | User-entered key, Keystore encryption, low spending cap; proxy before public launch |
| "Local" could be read as "never leaves my phone" | Clear onboarding copy: images go to the provider only when you tap Try on |
| On-device safety checks can be bypassed | Acceptable for personal use / closed beta; server-side checks arrive with the proxy |
| Lost phone or uninstall loses all photos and results | Explain in onboarding; "Save to gallery" for results; opt-in backup in Phase 3 |
| Result quality varies with poses, loose clothing, complex patterns | Strict capture guidance; feedback per result; try other adapters |
| Dependency on one vendor | Generic interface, contract tests, second adapter ready |
| PixelAPI details differ from public sources | Confirm against your account's docs in Phase 0; differences stay in the adapter |
| **Open:** is PixelAPI's quality good enough on our own photos? | Phase 0 benchmark |
| **Open:** which provider becomes the fallback? | Decide after Phase 0 |

---

## 12. UI Approach (building good-looking UI with AI)

AI-generated UI usually looks bad for three reasons: it is written **without a design
system** (every screen invents its own sizes and colors), **without a visual reference**
("make a nice wardrobe screen" leaves the AI guessing), and **without feedback** (the AI
never sees what it rendered). The process below fixes each of these.

### 12.1 Visual direction for Prova AI
- **The photos are the product.** The UI chrome stays neutral (near-white / near-black
  surfaces, one accent color) so it never competes with the clothes or changes how
  their colors look.
- Large images, edge to edge where possible; controls float over or sit below them.
- Signature components that deserve extra care: the camera guidance overlay, the
  before/after slider, the garment grid, and the **waiting screen** (a 20–45 s wait
  must feel intentional: show both input photos and clear progress text).

### 12.2 Process
1. **Design tokens first** (`:core:ui`): a Material 3 theme with a custom color scheme
   (generated with Material Theme Builder from one brand color), a type scale of ~5
   styles, a spacing scale on a 4/8 dp grid, and 2–3 corner radii. Dark theme from day
   one.
2. **Mockups before code.** Design the 5 key screens (onboarding, capture, wardrobe,
   try-on progress, result) as mockups first, in Figma or an AI design tool, and iterate
   there. It costs far less to fix a mockup than Compose code. Save the approved images
   in `docs/ui/` and attach them to every UI prompt.
3. **Components before screens.** Build a small library in `:core:ui` (buttons, garment
   tile, photo card, empty state, error banner, before/after slider, capture overlay),
   each with Compose `@Preview`s. Screens are then just layout of existing components.
4. **Rules the AI must follow**, written in the repo's `CLAUDE.md`:
   - Use only theme tokens: no hard-coded colors, `dp` values outside the spacing scale,
     or ad-hoc font sizes.
   - Build screens from `:core:ui` components; add a new component there instead of
     one-off styling in a screen.
   - Every screen has previews for: content, empty, loading, error, dark theme, and font
     scale 200%.
   - Touch targets ≥ 48 dp; content descriptions on images and icons.
5. **Let the AI see its output.** Add screenshot tests (Roborazzi, or Compose Preview
   Screenshot Testing) that render every preview to PNG. The AI renders, looks at the
   PNGs, compares them with the mockups, and fixes differences. Checking on an emulator
   with `adb exec-out screencap` works too.
6. **Review against a checklist** before merging a screen: matches the mockup; aligned
   to the spacing grid; at most one accent color and ~5 text styles; works in dark mode,
   at 200% font scale and on a small (360 dp wide) phone; real sample content, not
   placeholder text.
