# ADR-0009: Email-link sign-in implemented in Ktor

**Status:** Proposed\
**Date:** 2026-12-09

## Context

Accounts hold email and nickname only (product decisions). Testers should not
need to remember a password.

## Decision

Sign in with a one-time email link implemented in the Ktor server:

- A random 256-bit token, stored only as a hash, valid for 15 minutes, used once.
- Sessions are random tokens stored hashed in Postgres; the phone keeps its
  session in the iOS Keychain or Android Keystore; the web app uses an
  HttpOnly, Secure, SameSite cookie.
- Rate limits per email address and per IP address on link requests.

## Alternatives considered

- **Better Auth or similar libraries:** TypeScript only.
- **Hosted identity providers (Auth0, Clerk, Firebase Auth):** outside the EU
  host and hard to self-host.
- **Keycloak:** self-hostable but heavy for this size.
- **Passkeys:** good later; Better Auth has a plugin.

## Consequences

Sign-in depends on email delivery, so the SMTP setup must be reliable. Because
sign-in is our own code, its PRs get a security review against OWASP's
authentication guidance.
