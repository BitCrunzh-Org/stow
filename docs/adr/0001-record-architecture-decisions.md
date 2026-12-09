# ADR-0001: Record architecture and decisions in the repository

**Status:** Accepted (asked for by the owner, 2026-12-09)\
**Date:** 2026-12-09

## Context

The owner wants to approve the architecture, language, frameworks and
libraries before implementation, and wants the architecture kept in a
maintained markdown file with the decisions recorded.

## Decision

- `docs/architecture.md` describes the current architecture and is updated in
  the same PR as any change to it.
- Each significant decision is an ADR in `docs/adr/`, numbered, never
  rewritten after acceptance, and superseded by a new ADR when it changes.
- PRs that change `docs/architecture.md` or `docs/adr/` are labelled
  `spec-change` and need the owner's approval; the reviewer agent never
  approves them.

## Consequences

Agents must check the ADRs before choosing a library or pattern, and propose a
new ADR instead of silently deviating.
