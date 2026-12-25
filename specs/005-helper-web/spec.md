# 005 — Helper web app and alerts

**Design:** `specs/000-product/technical-design.md` §2 (Helper web app row), §3, §6, §8, §10 phase 6; `docs/architecture.md` ("How data flows" step 5); ADR-0004, ADR-0005, ADR-0009, ADR-0010, ADR-0015\
**Depends on:** slice 001 (planner), slice 002 (server) and slice 003 (user app screens), all done for what is needed here; slice 004 T-10 and T-11 (check-in cards, task form) for the tasks that touch them\
**Product specs:** `spec-helpers.md` (*Helpers*), `spec-tasks-and-replanning.md` (*Tasks*), `spec-views-and-reminders.md` (*Views*)

## Goal

A user can invite one helper, decide what the helper may see and do, and take
it back at any time. The helper signs in to a web app, sees first what may
need them, follows the plan with the detail their permissions allow, and gets
neutral alerts. Private tasks stay private: the helper sees only their share
of a day's load. When this slice is done, the owner can try both sides
himself with two email addresses.

## In scope

- `shared/domain`: permissions, presets, the rule for each action, alert
  rules, completion statistics.
- `shared/api`: the helper plan, connection, invitation, alert and activity
  types.
- `server`: invitations, connections, permission checks, the one helper
  serializer, helper actions, activity log, alerts, alert emails, web
  sign-in, serving the web app's files.
- `shared/client` and `shared/ui`: the helper web app's logic and screens;
  the Helpers screens and the two helper fields on tasks in the phone app.
- `apps/helper-web`: the Wasm entry point (ADR-0004), after a short spike.

## Out of scope

- Several helpers per user, one helper with several users, children, a helper
  phone app, encouragement (*Helpers* "Later").
- Web Push (OQ-3) and push nudges to phones (ADR-0015).
- Storing subtasks and showing them in the phone app: slice 006. This slice
  only adds the helper's side (AC-47).
- A statistics page in the phone app: a later slice. Until then the user sees
  the helper's numbers in "See what <helper> sees" (AC-12).
- Choosing how to hear about expired tasks (*Tasks* "Expired tasks"): a later
  slice, for user and helper together. The helper sees the expired list here.
- Showing the end-of-day answers to a helper (slice 004 AC-19).
- Feedback button, consent screen, account deletion, data export: phase 7.
- Giving the helper address to testers: trial gate (design §10).

## Privacy rules that apply (design §8)

1. **Data minimisation.** A helper account holds email and nickname only.
2. **Private tasks.** No API response, log, alert, email, push payload or
   statistic visible to a helper may contain a private task's title, time,
   type or note. Helpers see only the private share of a day's load.
3. **Permissions are enforced on the server** for every helper request.
   Hiding a button is not enough.
4. **A helper can never grant themselves anything,** change permissions,
   delete the user's account or export the user's data.
5. **No task text leaves the EU host** except to the user's own phone and,
   from this slice, to the browser of a helper the user has let in: not in
   emails, push payloads, logs, error reports or third-party services.
6. **Logs** contain no task text, notes or emails.
7. **Third-party services** are EU-based or self-hostable.

## Acceptance criteria

*Manual* means checked by the owner in a real browser or on a real phone.
Danish texts in this file are suggestions for the owner to read.

### Spike and web app shell

- **AC-1** Before the screens are built, a short spike shows one real screen
  from `shared/ui` in the browser with sample data and records in
  `specs/005-helper-web/spike.md`: does it work in current Chrome, Firefox
  and Safari; can it be used with the keyboard alone; are labels read by a
  screen reader; do æ, ø, å and dictation work in text fields; does it hold
  at 200 % zoom; how large is the first load. If keyboard use, screen-reader
  labels or text input do not work, the work stops and the owner chooses
  between fixing it and the fallback in ADR-0004. *(ADR-0004 "Decision";
  part manual)*
- **AC-2** The Stow server serves the web app under `/helper` from its own
  image. The page loads nothing from any other host, fonts included (Compose
  otherwise fetches missing fonts from Google), and a content security policy
  enforces it. *(ADR-0004; design §8.5, §8.7)*
- **AC-3** A browser that cannot run the app gets a plain page in Danish that
  says which browsers work, instead of a blank page. *(ADR-0004
  "Consequences")*

### Helper sign-in

- **AC-4** A helper signs in on the web with an email link, as in slice 002.
  A link asked for on the web opens the web app, never the phone app. A new
  helper gives a nickname. The session is the HttpOnly cookie; the token is
  never given to the page's code. *(ADR-0009; Helpers "Connecting" step 3)*
- **AC-5** Invitation and sign-in tokens never reach request logs, `Referer`
  headers or other hosts. Requests that change something with the cookie are
  refused when they come from another site. The web app keeps nothing about
  the plan in browser storage; it is in memory only. *(ADR-0009; design §8.5,
  §8.6; architecture "How data flows" step 1)*

### Inviting and connecting

- **AC-6** In the phone app, Helpers has "Invite a helper" ("Invitér en
  hjælper"). The user picks a preset, Support by default, and can switch
  single permissions. Stow shows a link and a 6-digit code, valid for 48
  hours. The user shares the link with the phone's own share sheet or copies
  it. A new invitation replaces an open one, and the user can cancel it.
  Stow does not ask for the helper's email. *(Helpers "Connecting" steps 1–2;
  decided question 1)*
- **AC-7** The helper opens the link, signs in and types the code. Before the
  code is right, nothing about the user is shown. Five wrong codes end the
  invitation. An expired, used, cancelled or unknown invitation gives one and
  the same message. *(Helpers "Connecting"; OQ-2)*
- **AC-8** The helper then sees the user's nickname and the offered
  permissions in plain words, and accepts them or asks for more or fewer. If
  they ask, the connection waits until the user has approved, adjusted or
  declined in the app. When it is settled, both see that they are connected
  and the helper view opens. *(Helpers "Connecting" steps 4–6)*
- **AC-9** Each user has at most one helper, and each helper account helps at
  most one user. Nobody can be their own helper. A refusal says what is in
  the way without naming anyone. *(Helpers intro; "Later")*

### Permissions

- **AC-10** The permissions and the four presets are exactly the table in
  *Helpers* "Permissions". They live in `shared/domain` with one rule per
  helper action. Every helper request is checked on the server against the
  connection as it is right then, before any data is read or changed. A test
  runs every action and every route against every preset. *(Helpers
  "Permissions"; design §8.3)*
- **AC-11** The user can change any permission at any time, and it takes
  effect at once, also for a web page already open. The helper is told what
  changed the next time they look. The helper can ask for more; the user
  approves or declines in the app. No helper request can change permissions,
  delete the account or export data. *(Helpers "Rules for permissions";
  design §8.4)*
- **AC-12** The phone app's Helpers screen shows who the helper is, their
  permissions, which day they were last active, **See what <helper> sees**
  (the helper's own screens, made from the same server answer the helper
  gets, read only), **Activity** and **Alerts sent**. *(Helpers "What the user
  can see about their helper")*
- **AC-13** "Ask me first" ("Spørg mig først") is off by default. While it is
  on, a task the helper adds waits outside the plan until the user approves
  or declines it, from a card in Today or the Helpers screen. The helper sees
  it as "Waiting for approval". *(Helpers "Rules for permissions"; decided
  question 4)*
- **AC-14** During setup the user can give temporary setup rights: adding and
  editing tasks, capacity, waking hours and busy time. They end when the user
  taps "Setup done" ("Opsætning færdig") or 24 hours after they were given,
  whichever comes first. Then only the chosen permissions are left. *(Helpers
  "Setting up together"; decided question 5)*
- **AC-15** The user can pause the helper until a chosen day and resume
  early. During a pause every helper request gets only "Access is paused
  until <day>", with no reason, and no alert is made; alerts missed during a
  pause do not come later. *(Helpers "Pausing"; worked example step 5)*
- **AC-16** The user can remove the helper, and the helper can leave, at any
  time without approval. Access ends at once. The other side sees "Your
  connection with <nickname> has ended." once. Tasks the helper added stay,
  open requests and unsent alerts are dropped. *(Helpers "Ending")*

### What the helper gets: one serializer

- **AC-17** All plan data for a helper comes from one server answer built by
  one serializer. It leaves out every private task with its occurrences,
  subtasks, moves, alerts and statistics. Where a shared task's history names a private
  one ("Moved to make room for …"), it says "another task". A private busy
  block has no title. An action on a private task's id gets the same answer
  as an id that does not exist. A test fills a plan with private marker texts
  and checks that no helper route, email or log contains any of them.
  *(Helpers "Private tasks"; design §8.2; CLAUDE.md "Architecture rules")*
- **AC-18** Each day shows its load against capacity with the private share,
  such as "7 of 8 points, 2 from private tasks" ("7 af 8 point, 2 fra private
  opgaver") and the same for the number of tasks. The load level counts
  private tasks too. *(Helpers "Private tasks"; decided question 9; OQ-4)*
- **AC-19** When a shared task is made private, it and everything about it is
  gone from the helper's next answer, also if the helper added it. When it is
  made shared again, it is back. *(Helpers "Private tasks")*
- **AC-20** Without "See statistics, move history and the waiting list", the
  answer holds none of the three. *(Helpers "Permissions")*
- **AC-21** While the page is open, changes show within a minute, and at once
  after the helper's own actions. If the server cannot be reached, the page
  says so and shows when the data is from. *(Helpers "Helper view")*

### The six areas

- **AC-22** The helper view has Attention, Plan, User's view, Statistics,
  Tasks and Connection ("Opmærksomhed", "Plan", "Brugerens visning",
  "Statistik", "Opgaver", "Forbindelse") and opens on Attention. It works
  from phone width to a wide screen. Buttons for actions the helper may not
  do are hidden, not greyed out. *(Helpers "Helper view")*
- **AC-23** **Attention** lists open alerts, tasks in the waiting list and
  tasks that keep sliding. Each can be marked Handled ("Håndteret"), which
  takes it off the list and changes nothing in the user's plan. When it is
  empty it says so calmly. *(Helpers "Helper view", "Alerts to the helper")*
- **AC-24** **Plan** shows today and the week, up to the look-ahead limit,
  with energy, load against capacity, status, anchor icon and moved mark,
  "Added by <helper>" and "Moved by <helper>" marks, and busy time. A task
  opens with its details and, if permitted, its move history and Undo.
  *(Helpers "Helper view", "Transparency"; Tasks "Undo and move history")*
- **AC-25** **User's view** shows Next, Today and Week with the same screens
  and the user's own detail settings, read only. Private tasks are left out,
  and one line says that private tasks are not shown. "Later today" on the
  user's phone is known only to that phone, so Next can differ then.
  *(Helpers "Helper view"; slice 003 AC-24, AC-35)*
- **AC-25a** In User's view the helper chooses between "Telefon" (the
  default) and "Tablet". The user's screen then shows in a frame as wide as
  a phone (400 dp) or a tablet (800 dp), laid out as the user's app is at
  that width. The choice lasts while the page is open. Where there is no
  room for more than a phone, the choice is hidden; where a tablet does not
  quite fit, the frame takes the room there is. *(Owner 2026-12-25)*
- **AC-26** **Statistics** shows done out of planned per repeating task with
  how often it moved, and overall per week and per task type, for the last 7
  days, last 30 days or chosen dates. What counts follows the *Tasks* table.
  Private tasks are left out, and a line says so. Numbers are plain counts:
  no red marks, streaks or grades. *(Tasks "Completion statistics")*
- **AC-27** **Tasks** lists all shared tasks and series, the waiting list and
  the expired list, with filter by type and priority. The helper can add,
  edit and delete within their permissions, using the same form as the phone
  app and with the same defaults. *(Helpers "Helper view"; Tasks "Task
  fields", "Expired tasks")*
- **AC-28** **Connection** shows the helper's permissions now, "Ask for
  more", setup rights with when they end, pause status, the alert settings
  (AC-37) and Leave. *(Helpers "Helper view")*

### What the helper can do

- **AC-29** Helper changes are the same actions the phone sends, applied by
  the same server code with the helper as the one who did it, followed by the
  same re-planning. Sending the same action twice applies it once. An action
  without permission is rejected with its own reason and changes nothing.
  *(architecture "How data flows" step 2; design §8.3)*
- **AC-30** Adding a task needs "Add tasks". With "Only tasks they added", a
  helper can edit and delete those tasks and no others. Private is not in the
  helper's form, and the server rejects a helper action that sets it.
  *(Helpers "Permissions"; Tasks "Task fields")*
- **AC-31** Moving a task, placing a waiting or expired task and undoing a
  move need "Move tasks". A move onto a full day is allowed, but Stow first
  says so and suggests the next day with room; if private tasks are part of
  the load it says "This day is full, partly from private tasks". *(Helpers
  "Private tasks"; Tasks "Manual moves")*
- **AC-32** A helper can never unanchor, drag, push or undo an Anchored task
  to another place. A helper who may edit the task can change its day or time
  in its form; it is logged like every other change. *(CLAUDE.md "Hard
  gates"; Tasks "Task fields"; OQ-1 (b) #161)*
- **AC-33** With "Change capacity, waking hours and busy time" the helper can
  change those. A private busy block shows only as busy time; the helper
  cannot change or remove it, and the server keeps it unchanged with its
  title. The time zone comes only from the user's phone. Other plan settings,
  detail settings, reminder settings and follow-up level need "Change the
  user's settings". *(Helpers "Permissions"; slice 002 AC-17; slice 003
  AC-50)*
- **AC-34** Marking done or skipped, and pushing the rest of the day, need
  their own permissions; push is off in every preset. The push preview for a
  helper names only shared tasks and gives the number of private ones that
  also move. Undo brings all of them back. *(Helpers "Permissions"; Tasks
  "Push the rest of the day")*

- **AC-47** A helper who may edit a task can add, rename and remove its
  subtasks. Ticking one needs "Mark tasks done or skipped". Both use the slice
  006 actions and are logged with the helper as the one who did it. *(Tasks
  "Subtasks"; slice 006 AC-6)*

- **AC-48** In an opened task, the buttons are easy to tell apart and the
  risky ones are hard to press by mistake:
  - Every button has an icon beside its word; the icon never stands alone.
  - **Done** is the most prominent: filled, full width, and right under the
    task's title and status, so it is reached without scrolling.
  - Move, Skip and Edit come after it, less prominent.
  - **Delete** stands alone at the very bottom, after the details and the
    history, in the error colour and never beside Done.
  - A button that acts at once asks first in a dialog that names the task:
    Skip, Delete, and Undo of a move in the history. The way back is offered
    in the same dialog and has the focus when it opens. Done does not ask;
    it keeps its short Undo.
  - Move and Edit open their own page, where nothing happens before the
    helper confirms or saves, so they ask nothing more. Ticking a subtask
    does not ask either, as the same press takes it back.

  Which buttons a helper has still follows AC-22. *(Owner 2026-12-25)*

- **AC-49** In Plan, each task of the day sits on a card of its own that
  clearly looks like something to press. On the card itself are a round
  tick for Done and a Move button, each only when the helper may do it
  (AC-22) and it fits the task. An Anchored task has the tick only. The
  tick has the short Undo and Move opens its page, as in an opened task
  (AC-48). A tick can be taken back as in slice 003 AC-39a: within its 5
  seconds, and later on a done task, by a helper who may mark tasks; it is
  logged in Activity. User's view stays only to look at (AC-25). *(Owner
  2026-12-25)*

### Alerts

- **AC-35** The server makes an alert, for shared tasks only and only for a
  connected, unpaused helper with "Get alerts", when:
  - **Late:** a fixed-time task with Alert helper if late is still not marked
    when the wait after its time has passed. Postponing the reminder does not
    stretch the wait. If Stow has moved the task meanwhile, the wait counts
    from its new time. "Medicin kl. 08.00 er ikke markeret som udført endnu."
  - **Not done:** the user answers No to "Did you go to the appointment?" and
    If not done is Tell the helper. "Tandlægen tirsdag blev ikke til noget.
    Der skal måske findes en ny tid."
  - **Waiting list:** a task goes to the waiting list. "Sortér gamle fotos
    venter på plads i planen."
  - **Done by at risk:** a task did not fit before its Done by date and was
    put on that day. "Boligskemaet (senest fredag) ligger fredag, som nu er
    over kapacitet."
  - **Keeps sliding:** a task has moved 3 times and the user's follow-up level
    is None. It needs "Answer keeps sliding" as well.

  Skipped tasks never alert. *(Helpers "Alerts to the helper"; Tasks "Helper
  alerts for undone tasks")*
- **AC-36** An alert closes by itself when it no longer holds. A Late alert
  then reads "Done at 10:35" ("Udført kl. 10.35"); a waiting task that got a
  place closes its alert. The helper can mark any alert Handled. A closed
  alert that was not yet emailed is not emailed. *(Helpers "When an alert
  closes")*
- **AC-37** The helper can turn email and browser notifications on or off,
  choose each alert at once or one summary a day, and set quiet hours, 22:00
  to 07:00 by default. Alerts in quiet hours wait until they end; nothing
  breaks them. *(Helpers "How alerts arrive"; decided questions 6, 7)*
- **AC-38** The email and the browser notification say only "Something in
  <nickname>'s plan may need you" ("Noget i <kaldenavn>s plan har måske brug
  for dig") with a link, never what or which task. Browser notifications come
  only while the web app is open. A failed email is tried again and the
  alert is in Attention meanwhile. *(Helpers "How alerts arrive"; design §6,
  §8.5; OQ-3)*
- **AC-39** At follow-up level None, "This one keeps sliding" goes to the
  helper: keep it, make it smaller (new title and lower energy) or let it
  go. The permission to answer is enough for that task, also without edit
  rights. The question is asked once. *(Tasks "Moved many times"; Views
  "Follow-up levels"; slice 004 AC-18)*

### Transparency in the phone app

- **AC-40** Activity lists every change the helper made, newest first, such
  as "Added Shopping", "Moved Laundry to Thursday" or "Marked Medicine done",
  with day and time. Alerts sent lists every alert with the text the helper
  saw. Both also show during a pause and after the connection has ended.
  *(Helpers "What the user can see about their helper"; worked example step
  5; decided question 8)*
- **AC-41** In the phone app, tasks the helper added are marked "Added by
  <helper>" on the task sheet, and the move history says "Moved by <helper>".
  *(Helpers "Transparency")*
- **AC-42** The task form gets "Alert helper if late" with how long to wait,
  for fixed-time tasks (suggested when the title is medicine), and "Tell the
  helper" under If not done. Both show only while the user has a helper, or
  when already set. *(Tasks "Task fields", "Task types")*

### Quality

- **AC-43** All new texts are Danish, in Compose resources or the server's
  text resources, plain and blame-free: they say what happened, never who
  failed. *(Helpers principles; slice 003 AC-42)*
- **AC-44** Every control on the web can be reached and used with the
  keyboard and has a screen-reader label; text and meaning never depend on
  colour alone. *(slice 003 AC-43)*
- **AC-45** Helper requests and alert jobs follow the slice 002 log rules
  (AC-23): no task text, nicknames, email addresses, tokens or codes in logs
  or error answers. *(design §8.6)*
- **AC-46** *manual* — The owner runs *Helpers* "Worked example" with two
  email addresses, a phone and a computer, from
  `specs/005-helper-web/walkthrough.md`.

## Open questions

Each is a GitHub issue labelled `spec-question`. A **proposed default** is
accepted by approving this spec.

- **OQ-1 May a helper change the day or time of an Anchored task?** (#161)
  *Tasks* says a helper with edit permission can set every field; the hard
  gate in CLAUDE.md says only the user unanchoring a task may move an
  Anchored one. Options: (a) no, the helper deletes a task they added and
  adds it again; (b) yes, only through the task's form, for tasks they may
  edit. **Recommended: (b)**, so a helper can note that the clinic changed a
  time. **Answered 2026-12-23 (card): (b)**; the gate in CLAUDE.md is clarified in
  the same PR.
- **OQ-2 Is the 6-digit code needed as well as the link?** (#162) **Proposed
  default: both**, so a link sent to the wrong person gives no access.
- **OQ-3 How do browser notifications arrive in the trial?** (#163)
  **Proposed default: only while the web app is open.** Notifications to a
  closed browser pass through Google, Mozilla or Apple. Email covers the rest.
- **OQ-4 What does the helper see of private tasks' share?** (#164) *Tasks*
  says a helper never sees that a private task exists; the later *Helpers*
  spec shows the share. **Proposed default:** *Helpers* wins, with the share
  of both points and number of tasks.
- **OQ-5 Small details** (#165). **Proposed defaults:**
  1. "See the plan" cannot be switched off on its own; pausing or removing
     the helper does that.
  2. A helper with "Only tasks they added" may also change the day of those
     tasks in the form, though not drag tasks.
  3. The helper is told until which day a pause lasts, as in the worked
     example.
  4. Quiet hours and the daily summary follow the user's time zone, so no
     time zone is stored about the helper. The summary comes at 08:00.
  5. "Last active" shows the day, not the time.
  6. Pictograms on shared tasks show to the helper.
  7. After the connection ends, Activity and the "Added by" marks keep the
     helper's nickname.
  8. The mockup's "Send a gentle check" button is left out: it is not in the
     reviewed *Helpers* spec.
