# ADR-0002: Kotlin Multiplatform as the main language

**Status:** Accepted (the owner chose Kotlin Multiplatform over TypeScript on 2026-12-09)\
**Date:** 2026-12-09

## Context

Stow needs an iPhone app first, then Android, a web app for helpers, a user
web view, print, and later watch apps (technical design §2). The planner rules
must behave the same on the server and the phone. The owner already works in
Kotlin (EQ-BOX-Key-Mapper) and wants to be able to read and maintain the code.

## Decision

Use Kotlin 2.5 for the shared logic, the apps, the helper web app and the
server, built with Gradle (Kotlin DSL). Only the Apple Watch UI is in Swift
(ADR-0011).

## Alternatives considered

| Option | For | Against |
| --- | --- | --- |
| **Kotlin Multiplatform + Compose Multiplatform + Ktor** (chosen) | One language the owner knows, from server to phone; shared logic runs natively on Android, iOS, JVM and Wasm; Compose UI is stable on Android and iOS; Kotlin/Wasm is stable since Kotlin 2.5 | Compose for Web is still Beta; no over-the-air updates, so every iPhone fix is a new TestFlight build; iOS builds need a Mac; fewer ready-made libraries for notifications and sync |
| TypeScript: Expo/React Native + React + Node | One language and one app for iPhone, Android and web; over-the-air updates; very large ecosystem | Not the owner's language; React Native instead of native toolkits |
| Flutter (Dart) | One UI toolkit for all clients | Dart only for clients; server or planner in another language |
| Native per platform | Best platform feel | Three codebases and three copies of the planner |

## Consequences

- Planner, domain model and sync are written once in common Kotlin and run on
  server, phone and web.
- Fixes during the trial week ship as new TestFlight builds (usually minutes to
  hours after the first approved build), not as instant over-the-air updates.
- CI needs a macOS runner to build and test the iPhone app. On a private repo
  macOS minutes cost more, so iOS jobs run on pull requests to `main` only.
