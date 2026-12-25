# 005 — Tasks

Each task is one PR (aim for under ~400 changed lines). Test-writer first,
then implementer. **Runs in**: *sandbox*, *CI*, *manual* as in slice 003.
The order gives something to look at early: screenshots of a real screen in a
browser after T-1 and of the helper's Plan after T-6. After T-9 the owner can
connect two accounts on his own server.

### Foundation

- [x] **T-1 Spike: Compose in the browser** — `apps/helper-web` with one real
      screen and sample data, `spike.md` with the findings and screenshots.
      *(AC-1)* — runs in: CI, manual (Safari, screen reader)
- [x] **T-1a Keyboard and screen reader on the web** — the focused control is
      announced on Tab (tried first, as it is not proven), the task form takes
      the keyboard and closes on Escape, emoji from our own server. If the
      announcement cannot be made to work, the owner is asked again.
      *(AC-2, AC-44; `spike.md` findings 1 to 3)* — runs in: sandbox, CI,
      manual (screen reader)
- [x] **T-2 Permissions in the domain** — `Permission`, presets,
      `HelperAccess`, `HelperRules`. *(AC-10, AC-14, AC-15)* — runs in:
      sandbox
- [x] **T-3 Connections on the server** — connection, invitation and request
      tables, stores, tokens and code. *(AC-6, AC-7, AC-9)* — runs in:
      sandbox (with a DB), CI
- [x] **T-4 Helper plan and the one serializer** — `HelperPlan`, `DayShare`,
      the route gate, `GET /api/helper/plan`, the private marker test.
      *(AC-17 … AC-20, AC-45)* — runs in: sandbox (with a DB), CI

### First look in the browser

- [x] **T-5 Web shell and sign-in** — serving `/helper`, headers, the plain
      fallback page, web sign-in with cookie. *(AC-2 … AC-5)* — runs in:
      sandbox, CI
- [x] **T-6 Helper view frame and Plan** — the six areas' navigation, Plan,
      polling, offline line. *(AC-21, AC-22, AC-24)* — runs in: sandbox

### Connecting

- [x] **T-7 Connection routes** — accept, ask for changes, change
      permissions, setup rights, pause, remove, leave, end notes. *(AC-8,
      AC-11, AC-14 … AC-16)* — runs in: sandbox (with a DB), CI
- [x] **T-8 Helpers in the phone app: invite and answer** — Helpers page,
      preset and permissions, link and code, share sheet, requests. *(AC-6,
      AC-8, AC-11)* — runs in: sandbox, CI
- [x] **T-9 Invitation and Connection on the web** — code, offered
      permissions, Connection area. *(AC-7, AC-8, AC-28)* — runs in: sandbox
- [x] **T-10 Helpers in the phone app: setup rights, pause, remove** —
      *(AC-12 part, AC-14 … AC-16)* — runs in: sandbox

### What the helper can do

- [x] **T-11 Helper actions on the server** — the one who acts in
      `ActionService`, `NOT_ALLOWED`, helper marks on tasks and moves,
      activity log. *(AC-29 … AC-31, AC-40)* — runs in: sandbox (with a DB),
      CI
- [x] **T-12 Settings and push by a helper** — private busy blocks kept,
      split of plan settings, push preview, undo of the whole push. *(AC-33,
      AC-34)* — runs in: sandbox (with a DB), CI
- [x] **T-13 Tasks area** — list, filters, waiting and expired lists, add,
      edit, delete. *(AC-27, AC-30)* — runs in: sandbox
- [x] **T-14 Actions in Plan** — move with the full-day notice, undo, done,
      skip, push, capacity and settings pages. *(AC-31, AC-33, AC-34)* — runs
      in: sandbox
- [x] **T-15 Anchored tasks and helpers** — server guard and form. *(AC-32)* — runs in: sandbox (with a DB), CI
- [x] **T-16 Ask me first** — proposals on the server, card in Today, Helpers
      screen, "Waiting for approval" on the web. *(AC-13)* — runs in: sandbox
      (with a DB), CI; after slice 004 T-10

- [x] **T-29 Subtasks for helpers** — server rules, form, ticking.
      *(AC-47)* — runs in: sandbox (with a DB), CI; after slice 006

### Seeing more

- [x] **T-17 User's view** — Next, Today and Week read only with the server's
      load. *(AC-25)* — runs in: sandbox
- [x] **T-18 Completion statistics** — `CompletionStats` and the Statistics
      area. *(AC-26)* — runs in: sandbox
- [x] **T-19 Phone: transparency** — See what <helper> sees, Activity, Alerts
      sent, last active, helper marks. *(AC-12, AC-40, AC-41)* — runs in:
      sandbox

### Alerts

- [x] **T-20 Alert rules and storing** — `AlertRules`, tables, the five
      kinds, closing, Late job. *(AC-35, AC-36)* — runs in: sandbox (with a
      DB), CI
- [x] **T-21 Attention** — alerts, waiting, sliding, Handled. *(AC-23)* —
      runs in: sandbox
- [x] **T-22 Alert emails and settings** — text, at once or daily, quiet
      hours, retry. *(AC-37, AC-38, AC-45)* — runs in: sandbox (with a DB), CI
- [x] **T-23 Browser notifications** — *(AC-37, AC-38)* — runs in: CI, manual
- [x] **T-24 Keeps sliding goes to the helper** — *(AC-39)* — runs in: sandbox
      (with a DB), CI; after slice 004 T-10
- [x] **T-25 Helper fields in the task form** — *(AC-42)* — runs in: sandbox;
      after slice 004 T-11

- [x] **T-30 Clearer buttons in an opened task** — icons, Done first, Delete
      apart, and a question before Skip, Delete and Undo of a move. *(AC-48)*
      — runs in: sandbox

- [ ] **T-31 Phone or tablet in User's view** — the choice and the frame.
      *(AC-25a)* — runs in: sandbox
- [ ] **T-32 Task cards in Plan** — a card per task with a tick and a Move
      button. *(AC-49)* — runs in: sandbox

### Checks and walk-through

- [x] **T-26 Scan and accessibility checks** — extend the slice 003 scans to
      the web app and helper routes. *(AC-43 … AC-45)* — runs in: sandbox, CI
- [x] **T-27 Image with the web app** — Dockerfile and self-hosting notes.
      *(AC-2)* — runs in: CI
- [x] **T-28 Walk-through** — `walkthrough.md`; the owner runs it. *(AC-46)*
      — *manual*
