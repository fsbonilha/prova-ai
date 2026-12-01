# ADR-0001: Strict quality gates (coverage, mutation testing, architecture and tamper rules)

- **Status:** accepted
- **Date:** 2026-12-01

## Context

The human does not read the code; the agent writes it in an unsupervised loop. Build, lint,
detekt and unit tests only prove that the code compiles and passes the tests the agent wrote
itself. Nothing proved that the tests are real, that module boundaries hold (design §4.2,
§5), or that the agent did not lower the bar from a module build file.

Calibrated on the real M2/M3 code (2026-12-01): branch coverage 81–84% in the try-on modules;
PIT killed 21/40 mutants in `:tryon:api` and 110/153 in `:tryon:engine` (131/153 counting
timeouts). One survivor was a real gap: negating `ProviderCapabilities.supports` broke no test.

## Decision

All gates run inside `./gradlew check`, so `scripts/verify.sh`, the Stop hook and CI run them.
They are configured only in protected files (`build-logic/`, `quality/`, `config/`).

1. **Branch coverage (Kover):** at least **80%** branch coverage in `:tryon:api`,
   `:tryon:engine`, `:tryon:provider-*`, `:core:security`, `:core:data`
   (`build-logic/.../Coverage.kt`). `testFixtures` and generated Hilt/Room/Compose code are
   excluded. The threshold only goes up.
2. **Mutation testing (PIT):** `:tryon:api` (PIT Gradle plugin) and `:tryon:engine` (its
   Android fork, `pl.droidsonroids.pitest`), via a `mutationGate` task
   (`build-logic/.../Mutation.kt`). It fails if the module has production code but PIT did not
   run or produced zero mutants. Every status other than KILLED counts as not killed,
   including TIMED_OUT. **Report-only** (`MUTATION_GATE_ENFORCED = false`) for one milestone
   cycle, then the human switches it on.
3. **Architecture rules** (`:quality:rules`, plain JUnit tests that read build files and
   sources): only `:app` depends on provider modules (tests may use the fake); `:tryon:api`
   depends on nothing; features, engine, providers and core depend only on `:tryon:api` and
   `:core:*`; nothing depends on `:app`; OkHttp/Retrofit, URLs and `TryOnProvider`
   implementations only in provider modules; provider code imported only by `:app`; no
   `print`; no `Log` call that mentions bytes, paths, files, URIs, keys or tokens.
4. **Tamper rules** (same module): module and root build files may not turn off, loosen or
   reconfigure checks, tasks or other projects; every `@Suppress` / `tools:ignore` has a
   reason in a comment on the same line or the line above; no baseline files.

## Consequences

- "Green" now means tested, mutation-checked (once enforced) and inside the design's
  boundaries, not only "compiles and passes".
- `check` gets slower: PIT adds about 2–3 minutes when the mutated modules change (Gradle skips
  it otherwise).
- Existing milestone branches (M2, M3, M4) must merge `main` and pass these gates.
- Kotlin produces some mutants no test can kill (coroutine state machines). They are listed in
  report-only mode; before enforcing, the human decides on TIMED_OUT handling and any further
  exclusions, based on the report.
- Adding a provider-specific dependency outside the allowed pairs needs a design change and a
  human edit of `quality/`.

## Alternatives considered

- **Konsist** for architecture rules: only a 1.0 beta exists and it embeds a Kotlin compiler
  version that can conflict with the project's; plain file-scanning tests cover the same
  rules with no new dependency.
- **Moving engine logic to a JVM module** so standard PIT works: not needed, because the
  Android fork works with AGP 9.5; it would also be a design change.
- **Counting TIMED_OUT as killed** (PIT's default): rejected for now so a hang can never pass
  as a kill; revisit with the report before enforcing.
- **Enforcing mutation testing immediately:** would block M2/M3 on Kotlin-generated noise
  before it is calibrated.
