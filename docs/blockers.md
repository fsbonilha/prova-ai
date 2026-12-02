# Blockers

The agent writes here when a milestone can't be finished without a human. One entry per
blocker; the human answers inline and sets the milestone back to `todo`.

Template:

```
## <date> — M<N>: <short title>
- Problem:
- What I tried:
- Options (with my recommendation):
- Needed from the human:
- Answer:
```

## 2026-12-01 — Gate: PIT in `:tryon:engine` can't run tests that read Android resources (not blocking)
- Problem: when PIT (`pl.droidsonroids.pitest`, configured in `build-logic/.../Mutation.kt`)
  runs `:tryon:engine`'s Robolectric tests, the module's resources aren't loaded ("No package
  ID 7f found"). A test that read `R.string` passed under Gradle but failed under PIT, and PIT
  then aborts the whole module ("Mutation testing requires a green suite"), so `verify.sh` fails.
  Also, on this machine (slow NTFS disk, little RAM) many worker tests exceed PIT's time limit:
  67 TIMED_OUT mutants in `ai.prova.tryon.engine.work` and 92 crashed PIT test processes in one
  run.
- What I tried: kept the resource lookup out of the engine's PIT-run tests — the notifier takes
  a `NotificationTexts` interface; the real resource texts are tested in `:app`
  (`NotificationTextsTest`). No gate file changed.
- Options (with my recommendation):
  1. **(Recommended)** In `Mutation.kt`, add the unit-test config directory
     (`build/intermediates/unit_test_config_directory/debugUnitTest/...`) to PIT's test
     classpath so Robolectric finds the merged resources, and raise PIT's `timeoutConst` for
     Robolectric-heavy modules (or count TIMED_OUT as killed, see ADR-0001).
  2. Leave as is: tests that need module resources live in `:app`.
- Needed from the human: decide on 1 or 2 (gate files are read-only for the agent).
- Answer:
