# ADR-0003: Expo (React Native) for the user app on iPhone, Android and web

**Status:** Proposed\
**Date:** 2026-12-09

## Context

The user app starts on iPhone for the trial, must follow on Android, and the
views spec lists "the user app on web" for later. It needs reliable local
notifications with Done and Postpone buttons, offline storage, drag and drop in
the week view, and Danish text.

## Decision

Build the user app with Expo SDK 58 (React Native 0.88) and Expo Router, from
one codebase for iPhone, Android and web. Use expo-notifications for local
reminders, expo-sqlite for offline storage, EAS Build for store builds and
TestFlight, and EAS Update for text and layout fixes during the trial.

## Alternatives considered

- **Bare React Native without Expo:** more setup work, no over-the-air updates
  out of the box, same result.
- **A home-screen web app (PWA) only:** no TestFlight needed, but iPhone
  notifications from web apps are less reliable and have no action buttons
  like Done and Postpone.
- **Kotlin Multiplatform or Flutter:** see ADR-0002.

## Consequences

- EAS Build and EAS Update are Expo services in the US. They hold app code
  only, never user data. Self-builders can build locally instead.
- The web build of the same app gives the user web view almost for free later.
- Native extensions (watch, widgets) are added through Expo config plugins and
  written in Swift or Kotlin.
