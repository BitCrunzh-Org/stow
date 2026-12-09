# ADR-0011: Thin native watch apps, later

**Status:** Accepted\
**Date:** 2026-12-09

## Context

Reminders already show on a paired Apple Watch with Done and Postpone in V1
(views spec). A watch app comes later. No cross-platform UI toolkit draws
watch screens.

## Decision

- V1: no watch app; notifications reach the watch through iOS.
- Later: a SwiftUI watch app in the Xcode project (it can use the shared
  Kotlin modules; the watchOS target is Beta), and a Wear OS app with Compose
  for Wear OS that uses the shared modules directly. Both are thin: they show
  the next task and send Done or Postpone to the phone app, which owns the
  plan and the sync.

## Consequences

Watch apps hold no planning logic, so the planner stays in one place.
