# ADR-0016: Mulberry Symbols as the task pictograms

**Status:** Accepted (owner, 2026-12-22)\
**Date:** 2026-12-22

## Context

On 2026-12-22 the owner asked for task icons or pictograms in Next, Today
and possibly Week, shown only when the user turns icons on. The product
decision of 2026-12-05 named ARASAAC. ARASAAC is CC BY-NC-SA, so it may not
be used commercially. The owner said to use another library if the licence
is a problem, and then chose Mulberry Symbols on a card the same day.

Mulberry Symbols is a set of about 3,400 SVG pictograms made for AAC users,
with many symbols suited to adults. Its `LICENSE.txt` reads:
"Copyright 2018-2026 Steve Lee. This work is licensed under the Creative
Commons Attribution-Share Alike License"
(https://creativecommons.org/licenses/by-sa/4.0/).

## Decision

- Task pictograms come from Mulberry Symbols (CC BY-SA 4.0).
- The app bundles a hand-picked subset of about 150 symbols that fit
  everyday and rare tasks: care, food, home, health, school and work,
  people, places, transport and leisure. Each SVG is converted to a Compose
  vector drawable in `shared/ui` resources without changing the drawing.
  Nothing is downloaded at run time, so no third party learns what the user
  plans (design §8).
- A task stores the symbol's Mulberry file name (for example
  `brush_teeth`) as an optional field. The server only checks the format
  (`[a-z0-9_]{1,64}`) and does not need the set. A name the app doesn't
  know shows the type icon.
- The pictogram is task content. It follows the same privacy rules as the
  title: it is never in notifications, logs or emails, and the helper
  serializer drops it for private tasks.
- Credit: the settings screen has an "Om Stow" line, "Piktogrammer:
  Mulberry Symbols © Steve Lee, CC BY-SA 4.0", with a link. The repository
  has a `NOTICE` file with the same text. The converted files are an
  adaptation and are kept under CC BY-SA 4.0. The app's own code is not
  affected.
- The Danish search words for each symbol are written by us. The owner
  checks them.

## Alternatives considered

- **ARASAAC:** CC BY-NC-SA. The non-commercial clause blocks later
  commercial use.
- **OpenMoji (CC BY-SA 4.0):** the same kind of licence, but in emoji style,
  and fewer symbols for daily-living tasks.
- **The full Mulberry set:** bigger app and a longer picker list, with
  little gain for the trial. More symbols can be added later.
- **Fetching symbols from a server at run time:** sends what the user plans
  to a third party, or needs our own image hosting.

## Consequences

- No new code library. The images are a new third-party asset, and they
  need the credit line.
- Adding symbols later only means adding drawables and catalogue entries.
- The picker's Danish words are a translation job the owner reviews.
- Share-alike applies to the symbol files we change, not to the app's code.
