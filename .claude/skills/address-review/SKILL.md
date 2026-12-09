---
name: address-review
description: Coding-agent procedure for responding to a REQUEST_CHANGES review - fix or rebut every blocking comment, push, and let the reviewer re-review. Argument is the PR number.
allowed-tools: Read, Grep, Glob, Edit, Write, Bash(./gradlew:*), Bash(git:*), Bash(gh pr view:*), Bash(gh pr diff:*), Bash(gh pr comment:*), Bash(gh api:*)
---

# Address review feedback

Argument: PR number (`$ARGUMENTS`). You act as the implementer (or as the
test-writer when the finding is about tests). Follow CLAUDE.md role rules.

1. Read the latest review and all unresolved review comments:
   `gh api repos/{owner}/{repo}/pulls/$ARGUMENTS/comments` and
   `gh pr view $ARGUMENTS --json reviews`.
2. For each `blocking:` comment, decide:
   - **Agree** — fix it. Keep the fix minimal and inside the task scope.
   - **Disagree** — reply in the comment thread with reasoning that cites the
     spec, CLAUDE.md or a test. Disagreeing is fine when the reviewer is wrong;
     do not make changes you believe are incorrect just to get approval.
   - **Out of scope** — reply, and open a GitHub issue for later.
   Reply to each blocking thread with what you did:
   `gh api -X POST repos/{owner}/{repo}/pulls/$ARGUMENTS/comments/<id>/replies -f body=...`
3. `nit:` comments: fix if trivial, otherwise reply briefly. Never let nits
   expand the PR.
4. Never delete, skip or weaken a test to make the review or CI pass.
5. `./gradlew check` must be green.
6. Commit `fix(T-n): address review` and `git push`. The push triggers the
   reviewer again.
