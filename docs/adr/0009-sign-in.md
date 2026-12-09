# ADR-0009: Email-link sign-in with Better Auth

**Status:** Proposed\
**Date:** 2026-12-09

## Context

Accounts hold email and nickname only (product decisions). Testers should not
need to remember a password.

## Decision

Sign in with a one-time email link using Better Auth and its magic-link
plugin, mounted in the Hono API, with sessions stored in Postgres.

## Alternatives considered

- **Own implementation:** small, but sign-in is easy to get subtly wrong.
- **Hosted identity providers (Auth0, Clerk, Firebase Auth):** outside the EU
  host and hard to self-host.
- **Keycloak:** self-hostable but heavy for this size.
- **Passkeys:** good later; Better Auth has a plugin.

## Consequences

Sign-in depends on email delivery, so the SMTP setup must be reliable.
