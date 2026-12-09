# ADR-0012: Print from web layouts

**Status:** Proposed\
**Date:** 2026-12-09

## Context

Printable day and week plans on paper are listed for later (views spec).

## Decision

Add print layouts (print CSS) to the user and helper web apps for the day and
week views. Users print from the browser or save as PDF. Only if testers need
scheduled or emailed PDFs do we add server-side PDF rendering, as a new ADR.

## Consequences

No extra service. Print shows the same data and privacy rules as the screen.
