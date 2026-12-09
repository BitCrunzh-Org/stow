# ADR-0010: Docker Compose; trial on Hetzner Cloud, Germany

**Status:** Proposed\
**Date:** 2026-12-09

## Context

Privacy and GDPR are central; where data is hosted matters, and self-hosting
must be possible (product decisions).

## Decision

- Ship the backend as one Docker Compose stack: Ktor server (also serving the helper
  web app and print pages), PostgreSQL and a Caddy reverse proxy with automatic HTTPS.
- Trial host: one Hetzner Cloud VM in Germany (German company, EU data
  centres), with Hetzner's data processing agreement.
- Nightly encrypted database backups to storage in Germany, kept 14 days.
- Mail through an EU SMTP provider, or any SMTP server when self-hosting.

## Alternatives considered

- **Scaleway or OVHcloud (France):** equally valid EU choices.
- **AWS, Google Cloud or Azure EU regions:** EU data centres, but US parent
  companies.
- **Managed Postgres:** less work, but harder to mirror for self-hosters.

## Consequences

We run and patch one VM ourselves. The self-hosting guide is the same setup.
