---
name: deliver-task
description: Orchestrate one task end to end - pick the next open task, run the test-writer subagent, then the implementer subagent, then open a PR with auto-merge. Use when asked to "do the next task" or "deliver T-n".
---

# Deliver a task

You are the coordinator. You do not write tests or production code yourself.

1. **Select.** Use the task the user named, or the first unchecked task in the
   lowest-numbered `specs/NNN-*/tasks.md`. Respect the phase gate in
   CLAUDE.md. Check that no open PR already covers it
   (`gh pr list --search "T-n"`).
2. **Branch.** `git switch -c task/NNN-T<n>-<short-name>` from fresh `main`.
3. **Tests first.** Run the `test-writer` subagent with: the spec folder, the
   task ID, and its ACs. Wait for its report.
4. **Implement.** Run the `implementer` subagent with the same inputs plus the
   test-writer's report. Do not pass it your own ideas about the solution.
5. **Pre-review (optional, recommended).** Run the `reviewer` subagent
   locally. If it finds blocking issues, send them back to the implementer
   (or to the test-writer for test issues) and repeat once.
6. **Verify.** `./gradlew check` must be green.
7. **Open the PR.** Push the branch and run
   `gh pr create --title "T-n: <summary>" --body-file <body>` using
   `.github/pull_request_template.md` filled in: task ID, ACs covered, tests
   added, manual verification needed. If `gh pr create` is unavailable
   (GraphQL blocked, as in Claude Code cloud sessions), use REST:
   `gh api repos/{owner}/{repo}/pulls -f title=... -f head=<branch> -f base=main -f body=...`.
   The repository's auto-merge workflow
   enables auto-merge on the PR.
8. **Stop.** The reviewer in GitHub Actions takes over. Review feedback is
   handled by the `address-review` workflow, not by this session.
