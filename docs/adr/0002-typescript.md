# ADR-0002: TypeScript as the main language

**Status:** Proposed\
**Date:** 2026-12-09

## Context

Stow needs an iPhone app first, then Android, a web app for helpers, a user
web view, print, and later watch apps (technical design §2; feature structure
"platforms"). The planner rules must behave the same on the server and the
phone. The trial is one week with two testers, so fixing things quickly
during the week matters. Most code will be written by coding agents under the
spec-driven process; the owner reviews it.

## Decision

Use TypeScript (strict) for the apps, the server and the shared packages.
Native watch apps are the exception (ADR-0011).

## Alternatives considered

| Option | For | Against |
| --- | --- | --- |
| **TypeScript: Expo/React Native + React + Node** (chosen) | One language for phone, web and server; Expo builds iPhone, Android and web from one app; over-the-air updates during the trial; largest ecosystem; agents write it very reliably | Phone UI is React Native, not the platforms' own toolkits; watch apps need native code |
| **Kotlin Multiplatform + Compose Multiplatform + Ktor** | Owner already uses Kotlin (EQ-BOX-Key-Mapper); logic shared natively with Android and Wear OS, and with watchOS through Kotlin/Native; Compose for iOS is stable since 1.8 (May 2025) | Compose for web is still beta (1.9, Sept 2025), so the helper web app would likely be a separate Kotlin/JS or TypeScript app; no over-the-air updates; smaller library choice for notifications and offline sync |
| **Flutter (Dart) + separate backend** | One UI toolkit for iPhone, Android and web; good performance | Dart only for clients, so the server or the planner is in another language, or the server is Dart too with a small ecosystem; Flutter web is heavy for a simple helper site; no native watch UI either |
| **Native per platform (Swift, Kotlin, TypeScript web)** | Best platform feel | Three codebases and three copies of the planner; too slow for a one-week trial |

If the owner wants to write and maintain code himself in Kotlin, Kotlin
Multiplatform is the second choice, and this ADR should be rejected in favour
of a Kotlin ADR before T-1 starts.

## Consequences

- One shared planner package runs on server and phone (ADR-0006).
- Agents and CI use one toolchain: Node 24, pnpm, Vitest, ESLint.
- Watch apps are the only place another language appears.
