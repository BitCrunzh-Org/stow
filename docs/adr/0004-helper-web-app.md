# ADR-0004: Helper web app in Compose for Web (Kotlin/Wasm)

**Status:** Proposed\
**Date:** 2026-12-09

## Context

Helpers use a browser (helpers spec). Their view has Attention, Plan,
Statistics, Tasks, Connection, and "User's view": the user's screens exactly as
they look on the phone.

## Decision

Build the helper app with Compose Multiplatform for Web on Kotlin/Wasm,
reusing `shared/ui` (including the user's screens for "User's view"),
`shared/client` and `shared/domain`. The Ktor server serves the built files.
A first task is a short spike that checks the Beta web target on current
Chrome, Safari and Firefox, including keyboard use and screen-reader labels.

## Alternatives considered

- **Server-rendered HTML from Ktor (kotlinx.html + htmx):** stable, light and
  accessible, all Kotlin; but "User's view" would be a second, hand-made copy
  of the phone screens. This is the fallback if the spike fails.
- **Kotlin/JS with a DOM library (Compose HTML, Kobweb):** stable DOM output,
  but no reuse of the Compose screens.
- **React + TypeScript:** a second language.

## Consequences

- Compose for Web is Beta: APIs may change between releases, and the app
  draws on a canvas, so browser print and some accessibility features are
  weaker. Print is handled by the server (ADR-0012).
- Kotlin/Wasm itself is stable since Kotlin 2.5; all current major browsers
  support it.
