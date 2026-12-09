# Stow

Planning support that adapts to your energy. Stow (working name) helps
neurodivergent people and people with PTSD remember everyday and rare tasks,
and re-plans what did not get done based on each day's energy and capacity.

**Status:** V1 trial prototype, setting up. The product and technical specs are
in [`specs/000-product/`](specs/000-product/).

- [Technical design](specs/000-product/technical-design.md)
- [Tasks and re-planning](specs/000-product/spec-tasks-and-replanning.md)
- [Helpers](specs/000-product/spec-helpers.md)
- [User views and reminders](specs/000-product/spec-views-and-reminders.md)

## How this repo is built

Spec-driven, by three agents with separate roles (see [`CLAUDE.md`](CLAUDE.md)):

| Agent | Runs where | Does |
| - | - | - |
| test-writer | Coding session (subagent) | Writes failing tests from acceptance criteria |
| implementer | Coding session (subagent) + `claude-address-review.yml` | Makes tests pass; answers review feedback |
| reviewer | `claude-review.yml` (GitHub Actions) | Reviews against spec + [`REVIEW.md`](REVIEW.md), approves or requests changes |

Flow for each task:

1. The coding agent runs `/deliver-task`: test-writer, then implementer, then
   opens a PR. `auto-merge.yml` turns on auto-merge.
2. `claude-review.yml` reviews the PR. Its `review-gate` check passes only on
   approval.
3. On "changes requested", `claude-address-review.yml` lets the coding agent
   fix or rebut each comment and push, which triggers a new review.
   After 3 rounds the PR is labelled `needs-human` and stops.
4. When `build` and `review-gate` are green, GitHub merges automatically.

Skills: `.claude/skills/` (`spec-slice`, `deliver-task`, `write-tests`,
`implement-task`, `review-pr`, `address-review`).

## Repository setup (owner, once)

The workflows need these settings, the same as in EQ-BOX-Key-Mapper:

- Secret `CLAUDE_CODE_OAUTH_TOKEN` for the reviewer and fixer agents.
- Variable `AUTO_MERGE_AUTHORS` if the coding agent's PRs come from an account
  other than `BitCrunzh-Agent`.
- Settings → General: allow auto-merge.
- A ruleset on `main` requiring pull requests and the status checks `build`
  and `review-gate`.
- Labels: `spec-change`, `spec-question`, `needs-human`.
- The Claude GitHub App installed on the repository.
