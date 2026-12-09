# ADR-0012: Print pages rendered by the server

**Status:** Proposed\
**Date:** 2026-12-09

## Context

Printable day and week plans on paper are listed for later (views spec). The
helper web app draws on a canvas (ADR-0004), which prints poorly.

## Decision

The Ktor server renders day and week plans as plain HTML pages with a print
stylesheet (kotlinx.html), using the same permission and privacy rules as the
API. Users and helpers open them from the apps and print or save as PDF from
the browser. Server-side PDF files only if testers need scheduled or emailed
plans, as a new ADR.

## Consequences

Print works the same from phone and web, with no extra service, and private
tasks follow the same rules as on screen.
