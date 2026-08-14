# Development Rules

## Scope And Branches

- `main` is the public release branch. `dev` is the active integration branch.
- Treat `revival-2026-baseline` as historical. Do not merge, rewrite, or modify it unless explicitly asked.
- Work in small vertical slices. Do not begin a later roadmap phase until the current phase has focused tests and a clean diff check.
- Preserve uncommitted user work. Never reset, revert, or rewrite published history without explicit approval.

## Commit Discipline

- Commit after each independently reviewable vertical slice, not at the end of a multi-phase cycle.
- A commit may include implementation, focused tests, and directly related strings or documentation. Do not combine unrelated workflows, CI, and roadmap changes by default.
- Before every commit inspect `git status --short`, `git diff --check`, `git diff --stat`, and `git log --oneline -10`.
- Stage explicit paths only. Do not use `git add -A` or `git add .` for broad feature work.
- Do not commit, push, amend, force-push, or rewrite history unless the user explicitly requests it.
- If a published commit has the wrong boundary, stop and ask whether to preserve it with a revert or rebuild the branch with `--force-with-lease`.

## Verification

- Run Gradle with JDK 17:
  `JAVA_HOME="/usr/lib/jvm/java-17-openjdk" PATH="/usr/lib/jvm/java-17-openjdk/bin:$PATH"`
- At minimum, run focused unit tests after each slice and `git diff --check` before handing it off.
- Before an integration commit, run `testDebugUnitTest`, `lint`, `assembleDebug`, `assembleRelease`, `compileDebugAndroidTestKotlin`, and `compileQaReleaseAndroidTestKotlin -Pandroid.testBuildType=qaRelease`.
- Keep public fixture data synthetic and run `./scripts/public-hygiene-check.sh` before release-facing commits.

## Proxmox Safety

- PVE 8 is the release gate. PVE 9 validation must not become a support claim without recorded live evidence.
- Ground API mutations in versioned fixtures and request-contract tests before exposing controls.
- Never replay a request after HTTP 401. Never automatically retry a destructive operation.
- Every mutation needs explicit resource identity, review/confirmation, typed errors, a returned UPID when available, and task follow-up.
- Do not expose a field for editing unless the app can safely establish its current value.

## Delegation

- Give each worker exclusive files or a clearly isolated layer. Do not assign overlapping production files to concurrent workers.
- After a worker is interrupted, inspect the actual worktree before continuing. Never assume an aborted patch applied.
- The lead owns integration, final review, commit boundaries, and release claims.
