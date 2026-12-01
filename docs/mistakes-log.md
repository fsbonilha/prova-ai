# Agent mistakes log

Each time something slips through or you correct the agent, add a row. Once a pattern shows up
**twice**, turn it into a guardrail, in this order of preference:

1. A tool rule (lint rule, type setting, import contract, test, gate) — enforced on every run.
2. A reviewer check in `.claude/agents/reviewer.md`.
3. A line in `CLAUDE.md` — the agent reads it, but nothing enforces it.

| Date | What happened | Why it was wrong | Guardrail added |
|------|---------------|------------------|-----------------|
| _example_ | Agent added a helper duplicating existing validation | Parallel abstraction; rules drift apart | "Search before creating" rule + `/garden` check |
