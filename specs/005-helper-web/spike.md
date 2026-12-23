# Spike: Stow's screens in the browser (T-1, AC-1)

Date: 2026-12-23. Compose Multiplatform 1.13.0, Kotlin/Wasm, production build.
`apps/helper-web` shows the phone's real Today view and task form from
`shared/ui` over made-up tasks. Nothing is sent or stored.

**Result:** everything AC-1 asks about works in Chrome, and Firefox shows the
page and takes text, with one gap: a screen reader most likely does not follow
the Tab key. AC-1 leaves the choice that follows to the owner (see "The choice").

## How it was checked

Automated runs against the built files on a local web server: Chromium
(Playwright) and Firefox 162 (WebDriver), both on Linux without a graphics
card. No real screen reader, no real dictation and no Safari was available;
those are listed under "Left for the owner".

| Question | Chrome | Firefox | Safari |
| - | - | - | - |
| Screen renders, mouse works | yes | yes | not checked |
| æ, ø, å typed in a text field | yes | yes | not checked |
| Composed text (what dictation and accents use) and paste | yes, simulated | not checked | not checked |
| Tab, Shift+Tab, Enter, visible focus | yes, see below | Tab moves focus; the rest not checked | not checked |
| Labels and roles exposed to a screen reader | yes | names seen for the form's fields | not checked |
| 200 % zoom | yes: nothing cut off, the page scrolls, focus scrolls into view | not checked | not checked |
| Requests to other hosts | none | not checked | not checked |

![Today](spike/1-i-dag.png)
![Keyboard focus on "Kalender"](spike/2-fokus.png)
![Task form](spike/3-opgave.png)
![200 % zoom](spike/4-zoom-200.png)
![Firefox](spike/5-firefox.png)

## First load

| File | Raw | gzip |
| - | - | - |
| Skia (drawing engine), changes only with a Compose upgrade | 7.4 MB | 3.0 MB |
| Stow's code | 5.4 MB | 1.6 MB |
| JavaScript | 0.9 MB | 0.15 MB |
| **Total** | **13.7 MB** | **4.8 MB** |

Strings, icons and symbols come on top, loaded when used. About 5 seconds to a
usable page at a simulated 10 Mbit/s with compressed files. The two Wasm files
have content hashes in their names, so later visits can use the browser's cache.

## Findings

1. **Screen reader and Tab.** Compose keeps a hidden copy of the screen for
   screen readers with Danish names and roles (heading, button, tab, text box),
   and activating an item there works: Save and the round tick were both done
   that way. But the browser's own focus stays on the canvas when Tab moves
   between items, and Compose 1.13.0 does not mark the focused item in the
   copy. A screen reader should therefore read the page with its own arrow keys
   but say nothing on Tab. This is read from the page and Compose's source, not
   heard in a screen reader.
2. **The task form does not take the keyboard.** When it opens, focus is not
   moved into it, Tab goes on to the page behind it, and Escape does not close
   it. The phone never needed this. It is in our code and can be fixed there.
3. **Emoji show as empty boxes.** Compose normally fetches missing fonts from
   Google, which AC-2 forbids, so `fontFallbackUrl` is `null`. Danish, Polish and
   Cyrillic letters work; emoji and Japanese do not. The same setting can point
   at our own server, which could serve an emoji font.
4. **No WebGL, no page.** Without WebGL the page is blank, also in a browser
   that supports Wasm. AC-3's plain page must cover this too.
5. **Compression matters.** The server must send the Wasm files compressed and
   cacheable: 4.8 MB instead of 13.7 MB.

Findings 2 to 5 belong in the later tasks of this slice. They need no new
library; an emoji font would need its licence noted.

## The choice

**The owner chose on 2026-12-23 to continue with Compose for Web and fix the
gaps.** T-1a does findings 1 to 3; findings 4 and 5 go with the server's `/helper`
page (AC-2, AC-3). The two options were:

- **Continue with Compose for Web** (recommended): the phone's screens are
  reused, "User's view" is the real thing, and findings 2 to 5 are fixed on the
  way. For finding 1 we try to announce the focused item ourselves. That is not
  proven yet, so it should be tried early.
- **The fallback in ADR-0004** (HTML from Ktor): ordinary web pages, better for
  screen readers and much lighter to load, but every helper screen and "User's
  view" is built a second time.

## Left for the owner

- Open the page in Safari on a Mac or iPhone.
- Read it with a real screen reader (VoiceOver or NVDA), with arrow keys and Tab.
- Dictate a title into the task form.

Run it with `./gradlew :apps:helper-web:wasmJsBrowserDevelopmentRun`.
