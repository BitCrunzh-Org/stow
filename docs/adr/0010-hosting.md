# ADR-0010: Docker container on the owner's NAS

**Status:** Accepted\
**Date:** 2026-12-09

## Context

Privacy and GDPR are central; where data is hosted matters, and self-hosting
must be possible (product decisions). The owner runs a NAS at home in Denmark
with MariaDB already on it, and wants the Stow server to run there as a Docker
container.

## Decision

- **Where:** the trial server runs on the owner's NAS in Denmark, as Docker
  containers managed with one Docker Compose file. The owner is the data
  controller; no hosting company processes the data, so no data processing
  agreement with a host is needed.
- **Containers:** the Ktor server (which also serves the helper web app and
  print pages) and a Caddy reverse proxy with automatic HTTPS (Let's Encrypt).
  If the NAS already has a reverse proxy, the server container can sit behind
  that one instead. The database is the NAS's existing MariaDB
  ([ADR-0005](0005-backend.md)), reached over a private Docker or LAN network,
  never exposed to the internet.
- **Image:** one multi-arch image (`linux/amd64` and `linux/arm64`) built in CI
  and published to GitHub Container Registry (private), so it runs on Intel
  and ARM NAS models.
- **Reaching the NAS from outside:** a domain (or dynamic DNS name) pointing to
  the home connection, with only port 443 (and 80 for certificate renewal)
  forwarded to the reverse proxy. TLS ends on the NAS. Tunnels that end TLS at
  a third party (for example Cloudflare Tunnel) are not used, because task text
  would pass through that party in clear text (technical design §8).
- **Backups:** nightly `mariadb-dump` of the Stow database, encrypted, with a
  copy off the NAS (a second disk or location in the EU), kept 14 days. Restore
  is tested once before the trial.
- **Mail:** through an EU SMTP provider; home connections are usually blocked
  or distrusted for sending mail directly.
- **Self-hosting:** the same Compose file, with an optional MariaDB service for
  people who don't already run one.

## Alternatives considered

- **Hetzner Cloud VM in Germany:** the earlier proposal. Professional uptime and
  network, but data leaves the owner's hands and needs a processor agreement.
- **Scaleway or OVHcloud (France):** equally valid EU cloud choices, same
  trade-off.
- **Cloudflare Tunnel or similar:** no port forwarding needed, but TLS ends at a
  US company, which breaks the privacy rules.
- **A separate PostgreSQL container on the NAS:** possible, but duplicates the
  MariaDB the owner already runs and backs up.

## Consequences

- Uptime depends on the home power and internet connection. The phone app
  keeps working offline (local plan and local reminders, [ADR-0007](0007-offline-sync.md),
  [ADR-0008](0008-reminders.md)) and syncs when the server is back, so short
  outages are tolerable for the trial; helper alerts and sign-in links wait.
- The owner patches the NAS, Docker and MariaDB; we document the update steps.
- The home IP address is visible behind the domain. A dynamic IP needs a DNS
  updater on the NAS or router.
- Moving to a cloud host later is a change of where the same Compose stack
  runs, plus a database dump and restore.
