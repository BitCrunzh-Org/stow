# ADR-0004: Separate React + Vite web app for helpers

**Status:** Proposed\
**Date:** 2026-12-09

## Context

Helpers use a browser (helpers spec). Their view is richer than the user's:
Attention, Plan with load and energy, Statistics, Tasks, Connection, and a
preview of the user's own screens.

## Decision

Build the helper app as a React single-page app with Vite and TanStack Router,
served by the API host. It shares `domain`, `api-client` and `i18n` with the
user app. The "User's view" area reuses the user app's screens from its web
build.

## Alternatives considered

- **Helper screens inside the Expo app's web build:** one app less, but the
  helper layout is desktop-first and very different; mixing roles in one app
  also risks showing helper features to users.
- **Next.js:** server rendering is not needed for a signed-in app and adds a
  server runtime.

## Consequences

Two front-end apps to maintain, but they share all logic and text.
