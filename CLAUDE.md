# Prova AI — agent instructions

Android virtual try-on app, **proof of concept**. The approved design is
`docs/design.md`. The work queue is `docs/plan.md`. Read both before starting work.

## How to work (unsupervised loop)
1. Open `docs/plan.md` and take the **first `todo` milestone that you can start**: skip
   milestones marked **[human checkpoint]** (the human does those) and any milestone
   whose `depends on` is not `done`. Set it to `in-progress`.
2. Work on a branch named `m<N>-<short-name>` (e.g. `m3-pixelapi-adapter`), created from
   `main`, or from the previous milestone's branch if its PR is not merged yet.
   `main` is protected on GitHub: it changes only through a pull request with green CI.
   Never commit or push to `main`, never force-push, never merge a PR.
3. Implement only that milestone's scope. If you find something out of scope, add it to
   the "Later" list in `docs/plan.md` instead of doing it.
4. Run `scripts/verify.sh` until it passes. Fix the cause of a failure; never delete,
   skip or weaken a test, lint rule or check to make it pass.
5. Ask the `reviewer` agent to review the milestone diff against `docs/design.md` and
   this file. Fix every real finding, then run `scripts/verify.sh` again.
6. Tick the acceptance criteria in `docs/plan.md`, set the status to `done`, and commit
   with a message `M<N>: <summary>`. Push the branch (`git push -u origin m<N>-<name>`)
   and open a draft PR (`gh pr create --draft --base main`, or the previous milestone's
   branch if it is not merged). The PR description is the milestone report: each
   acceptance criterion → the tests that prove it, the reviewer's verdict, assumptions
   you made. The human reviews and merges.
7. Continue with the next milestone you can start. When none is left (everything
   remaining is done, blocked, a human checkpoint, or depends on one), stop and write a
   short summary: milestones finished, PRs opened, blockers, and what the human needs
   to do next.

### When stuck
If a milestone can't be finished after a real attempt (missing information, an external
API that differs from the design, a decision only a human can make):
- Write the problem, what you tried, and the options in `docs/blockers.md`.
- Set the milestone to `blocked`, commit the work in progress on its branch, push it,
  and move to the next milestone that does not depend on it.
- Never guess at product decisions, invent API behavior, or hard-code around a blocker.

## Definition of done (every milestone)
- `scripts/verify.sh` passes (build, unit tests, Android Lint, detekt, and screenshot
  tests once they exist).
- New logic has unit tests. New provider adapters pass the shared contract tests.
- New screens have previews for: content, empty, loading, error, dark theme, font
  scale 200%; and screenshot tests for those previews.
- `docs/plan.md` updated. Design changes go into `docs/design.md` in the same commit,
  with the reason.
- In mutation-tested modules (`:tryon:api`, `:tryon:engine`), every mutant that PIT lists
  in code you wrote or changed is killed by a test, even while the gate is report-only.
- Branch pushed and a draft PR open, with the milestone report as its description.

## Guardrails (how the bar is protected)
The human does not read the code. Quality comes from the gates and the `reviewer` agent,
so treat them as the definition of correct, never as obstacles.
- **Automatic checks:** after every `.kt` edit a hook runs detekt on that file's module
  (`scripts/detekt-file.sh`); fix what it reports before moving on. Before you stop, a
  hook runs `scripts/verify.sh` and blocks if it fails. CI runs the same script.
- **Gates inside `check`** (docs/decisions/0001-quality-gates.md):
  - branch coverage ≥ 80% (Kover) in `:tryon:*`, `:core:security`, `:core:data`;
  - mutation testing (PIT) in `:tryon:api` and `:tryon:engine`;
  - architecture and tamper rules in `:quality:rules` (module dependencies, where vendor and
    network code may live, logging, suppressions, build-file tampering).
  When one fails, fix the code or add a real test. Never game it (assertion-free tests,
  tests that restate the implementation, code moved out of a gated module).
- **Gate files are read-only for you:** `scripts/**`, `config/**` (detekt, lint),
  `build-logic/**`, `quality/**`, `settings.gradle.kts`, `gradle.properties`, the Gradle
  wrapper, `.github/**`, `.claude/**` and this file. Don't change them by any route (shell,
  `git`, generated files). If a gate seems wrong, write it in `docs/blockers.md`.
- In module `build.gradle.kts` files, never turn off or loosen a check
  (`ignoreFailures`, `abortOnError`, `warningsAsErrors = false`, baselines, disabled
  tasks).
- No `@Suppress`, `@SuppressLint` or `tools:ignore` unless a comment on the same line
  says why. Fix the code instead where you can.
- **Search before creating:** reuse existing types, errors and helpers; don't build a
  parallel abstraction.
- **Dependencies:** only libraries from the stack in design §4.1 or named by the
  milestone. Anything else goes to `docs/blockers.md` first.
- Never weaken, skip or delete a test to make it pass. Every new test must fail
  without the code it covers.
- Architectural choices not settled by `docs/design.md`: record them as an ADR in
  `docs/decisions/` (copy `0000-template.md`).
- When the human corrects something that slipped through, log it in
  `docs/mistakes-log.md` together with the guardrail that now prevents it.

## Commands
| Task | Command |
|---|---|
| Everything the hook and CI run | `scripts/verify.sh` |
| Build | `./gradlew assembleDebug` |
| Unit tests | `./gradlew testDebugUnitTest` |
| Lint + detekt + tests + coverage + mutation + rules | `./gradlew check` |
| Coverage report for one module | `./gradlew :tryon:engine:koverHtmlReportDebug` (JVM modules: `koverHtmlReport`) |
| Mutation testing for one module | `./gradlew :tryon:engine:mutationGate` (report: `build/reports/pitest/`) |
| Architecture and tamper rules | `./gradlew :quality:rules:test` |
| Record screenshots (after an intended UI change) | `./gradlew recordRoborazziDebug` |
| Verify screenshots | `./gradlew verifyRoborazziDebug` |
| Real PixelAPI smoke test (human only, uses credits) | `PIXELAPI_KEY=... ./gradlew :tryon:provider-pixelapi:smokeTest` |

Toolchain on this machine: JDK 17, Android SDK at `$ANDROID_HOME`
(`/mnt/data/android-sdk`), `adb` and `emulator` on PATH. Use the Gradle wrapper, never a
system Gradle.

## Architecture rules (from docs/design.md)
- Module layout as in design §4.2. Feature modules depend on `:tryon:api` only, never on
  a provider module. Only `:app` wires provider modules in.
- Vendor-specific code (URLs, JSON, auth, error codes) lives only inside its
  `:tryon:provider-*` module.
- Every provider adapter maps errors onto `TryOnError` and passes the shared contract
  tests in `:tryon:api` test fixtures.
- Tests never hit the network. Use `FakeProvider` or MockWebServer with recorded
  fixtures in `src/test/resources`.
- No Prova backend. All user data stays on the device (design §4.5, §7).

## Security rules
- **Never** put an API key in code, resources, `BuildConfig`, test fixtures or git. The
  app reads it from the encrypted `SecretStore`; the smoke test reads `PIXELAPI_KEY`
  from the environment.
- Never log image bytes, file paths of user photos, or API keys.
- Images are written only through the encrypted image store.
- App data is excluded from backup (`dataExtractionRules`).

## UI rules (design §12)
- Use only tokens from the `:core:ui` theme: no hard-coded colors, no font sizes outside
  the type scale, no `dp` values outside the spacing scale (4, 8, 12, 16, 24, 32, 48).
- Build screens from `:core:ui` components. If you need a new visual element, add it to
  `:core:ui` with previews first.
- Match the approved mockups in `docs/ui/`. If a mockup is missing for a screen, stop
  and add a blocker instead of inventing the design.
- After rendering screenshots, open the PNGs and compare them with the mockups before
  calling a screen done.
- Touch targets ≥ 48 dp; content descriptions on images and icon buttons.

## Kotlin style
- Kotlin, coroutines + Flow, Hilt, Jetpack Compose (Material 3).
- Use a Gradle version catalog (`gradle/libs.versions.toml`) for every dependency.
- Prefer small, pure functions; keep Android types out of `:tryon:api` and domain code.
