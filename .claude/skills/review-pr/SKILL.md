---
name: review-pr
description: Reviewer procedure. Review a pull request against the spec, CLAUDE.md and REVIEW.md, post inline comments, and submit an APPROVE or REQUEST_CHANGES review. Argument is the PR number.
allowed-tools: Read, Grep, Glob, Bash(gh pr view:*), Bash(gh pr diff:*), Bash(gh pr review:*), Bash(gh pr comment:*), Bash(gh api:*), Bash(git log:*), Bash(git diff:*), mcp__github_inline_comment__create_inline_comment
---

# Review a pull request

Argument: PR number (`$ARGUMENTS`).

1. **Context.** `gh pr view $ARGUMENTS --json title,body,headRefOid,commits`
   and `gh pr diff $ARGUMENTS`. Read `CLAUDE.md`, `REVIEW.md`, and the spec,
   plan and tasks for the task IDs in the PR body. Read existing review
   threads, including the author's replies, with
   `gh api repos/{owner}/{repo}/pulls/$ARGUMENTS/comments`.
2. **Earlier rounds.** For each of your earlier blocking comments, decide:
   fixed, convincingly answered by the author (accept it), or still open.
   Do not repeat findings that were resolved or reasonably rebutted.
3. **Check, in this order:**
   1. Does the PR implement exactly the claimed task and ACs — nothing missing,
      nothing extra?
   2. Does every claimed AC have a test that would fail without the change?
      Were any tests deleted, skipped or weakened?
   3. Every blocking rule in `REVIEW.md` (safety, input correctness,
      architecture, resource safety, bugs).
   4. Nits.
4. **Comment.** One inline comment per finding using
   `mcp__github_inline_comment__create_inline_comment`, prefixed `blocking:`
   or `nit:`. Cite the spec section or rule. Suggest a concrete fix.
5. **Verdict.** Submit exactly one review on the PR:
   - No blocking findings:
     `gh pr review $ARGUMENTS --approve --body "<summary>"`
   - Any blocking finding:
     `gh pr review $ARGUMENTS --request-changes --body "<summary>"`
   The summary lists: verdict, blocking findings, ACs verified by tests, and
   anything the owner must verify manually.
6. If the PR touches `specs/000-product/`, `docs/architecture.md`, `docs/adr/`,
   `specs/trial-readiness.md` or
   `.github/workflows/`, or carries the `spec-change` label, never approve.
   Still post your findings, then submit a comment-only review
   (`gh pr review $ARGUMENTS --comment`) whose summary starts with
   "Needs owner review". Do not request changes for this reason alone: the
   owner's approval opens `review-gate`, and a bot "changes requested" would
   only start the fix loop. Request changes only for real blocking findings.
