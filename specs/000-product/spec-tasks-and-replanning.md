# Huske spec: tasks and re-planning (V1)

2026-12-05 · @Brian

This spec defines what a task is and how Huske moves undone tasks, for the 1-week trial prototype. It covers groups 1 and 2 of the [feature structure](https://claude.ai/artifact/RK3tbB9Pm35CLaKLo9QSkt). It also covers busy time for school and work, and completion statistics. Views, reminders and helper permissions get their own specs and are only mentioned here where the rules depend on them.

Two principles drive every rule below. Anchored tasks never move. A task only moves when its time has passed undone, when the user asks, or to make room for a more important task.

Brian reviewed this spec on 8 December 2026. It is the agreed basis for building tasks and re-planning in V1.

> Copied from the reviewed Claude Doc https://claude.ai/artifact/GkaUSWF4FWYhxximEZ3fjF on 2026-12-09. "Huske" is the earlier working name of Stow.

## Task fields

A task needs only a title and a date. Every other field has a default taken from the task type, so creating a task takes one step.

| Field | Values | Default | Required |
| --- | --- | --- | --- |
| Title | The user's own words | None | Yes |
| Type | Daily care, Appointment, Household, Birthday, Other | Other | No |
| Date | A day. For repeating tasks, the first day | Today | Yes |
| Time mode | Fixed time, or open for the day | Open for the day | No |
| Time | A time of day, only with fixed time | None | With fixed time |
| Preferred time of day | Morning, afternoon, evening or any | Taken from the first planned time, else any | No |
| Duration | Minutes. Used to find a free slot and draw the calendar | 30 min | No |
| Can move | Can move, or Anchored | From type | No |
| Priority | Low, Normal, High | Normal | No |
| Energy | 1 light, 2 medium, 3 heavy | From type | No |
| Rest after | Minutes kept free after the task, such as after a psychologist visit | None | No |
| Repeats | None, daily, chosen weekdays, every N days, monthly, yearly | None | No |
| Cancel near next repeat | Off, or a number of days | 2 days | No |
| Done by | A last date the task may be moved to | None | No |
| Auto-move | Follow the user's default, or off for this task | Follow default | No |
| Alert helper if late | Off, or on with how long to wait after the time | From type | No |
| If not done | Nothing, suggest a follow-up task to the user, or tell the helper | From type | No |
| Private | Hidden from helpers, neutral label on lock screen | Off | No |
| Note | Free text | None | No |

The user and a helper with edit permission can set every field. Only the user can set Private. A helper never sees that a private task exists.

**Priority is not the same as ****Anchored****.** Anchored says the task never changes day, such as brushing teeth or a birthday, however small it is. Priority says which movable tasks Huske protects first when there is not room for everything.

**Anchor icon.** Anchored tasks show a small anchor icon in every view, so the user can see at a glance that the task stays put. If the user tries to drag an anchored task to another day, it resists, and Huske asks whether to unanchor it first.

**If not done.** This applies when the user confirms a task was not done, such as a missed appointment. Suggest a follow-up task offers the user a new movable task, such as "Rebook: dentist". Tell the helper sends the helper a neutral note so they can act, and needs a helper with permission.

**Cancel near next repeat.** If a repeating task would be moved to within this many days of its next repeat, Huske cancels it instead of moving it. It shows as "Cancelled, next one is on <day>". With the setting off, the task moves as usual.

## Task types

There are five neutral types, and each one only sets defaults. The user can change any default on a single task, such as making one household task Anchored.

| Type | Examples | Can move | Energy | Time mode | Repeats | Alert helper if late | If not done |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Daily care | Medicine, brushing teeth, eating | Anchored | 1 | Fixed time | Daily | Off, but suggested when the title is medicine | Nothing |
| Appointment | Doctor, psychologist, school meeting | Anchored | 2 | Fixed time | None | Off | Suggest a follow-up task |
| Household | Vacuuming, laundry, shopping | Can move | 2 | Open for the day | None | Off | Nothing, it moves |
| Birthday | Mum's birthday | Anchored | 1 | Open for the day | Yearly | Off | Nothing |
| Other | Anything else | Can move | 1 | Open for the day | None | Off | Nothing, it moves |

An undone appointment cannot just move, because the appointment itself has passed. The next morning Huske asks the user: "Did you go to the appointment?" If the answer is no, Huske follows the task's If not done setting. By default it suggests a movable task "Rebook: <title>". The user or helper can change that to tell the helper instead.

## Subtasks

A task can optionally be broken down into subtasks. Both the user and a helper can add, edit and remove subtasks.

- **Done one by one.** Each subtask has its own checkbox and is marked done on its own.
- **Main task is marked separately.** The main task is never completed automatically. When the last subtask is marked done, Huske asks the user whether the main task should also be marked done.
- **Progress.** The main task can show progress, for example "2 of 5 done". Whether progress is shown is an app-wide setting for now.
- **No own timing.** Subtasks have no reminders, times or days of their own. They follow the main task, including when it is moved.
- **History.** Changes to subtasks are logged in the task's history with who made them. The task view itself does not show whether a subtask was added by the user or a helper.

## Busy time: school and work

Busy time is a block in the calendar, such as school, work or a day at a treatment centre. It is not a task to do, but no tasks are planned inside it. It is part of V1 because work or school decides how much room the rest of the day has.

- **Setup asks once:** "Do you go to school or work? Which days and hours?" It can be skipped and added later.
- **Fields:** title, days and hours (usually repeating weekly), energy cost, rest after, and private.
- **Energy counts.** A busy block's energy counts toward the day's energy limit, but not toward the number of tasks. A work day of 4 points leaves less room for tasks.
- **Rest after.** No tasks are planned in the rest time after a block, such as 60 minutes after school.
- **Pauses.** A block can be paused for a date range, such as holidays or sick days. Those days then get their full capacity back.

## Task status and repetition

Each day a task is planned is its own occurrence with its own status. Marking or moving one occurrence never changes the rest of a repeating series.

| Status | Meaning | Set by | What happens next |
| --- | --- | --- | --- |
| Planned | Waiting to be done | Huske | If its slot passes undone, Huske looks for a new slot |
| Done | The user did it | User, or helper with permission | Counts as done in statistics |
| Skipped | Not needed this time, such as no laundry this week | User | Never counts as missed, never alerts. Left out of statistics |
| Moved | Placed on another slot or day | Huske, or user or helper by hand | Becomes Planned in the new slot. Logged in move history |
| Cancelled | Dropped because the next repeat is near | Huske | Counts as not done in statistics. Visible in history |
| Waiting | No room found, so it is in the waiting list | Huske | Placed again as soon as room appears |
| Missed | An Anchored task that was not done | Huske at end of day | Stays on its day. Follows If not done |
| Expired | Its Done by date has passed and it was not done | Huske at the end of the Done by day | Leaves the plan and the waiting list and goes to the list of expired tasks. Never moved automatically again |

Rules for repeating tasks:

1. **Cancel near next repeat.** A repeating task that would move to within its set number of days of the next repeat is cancelled instead. The days are counted back from the next repeat. Weekly vacuuming missed on Saturday with a 2-day setting can move up to Wednesday; Thursday and Friday are within 2 days of the next Saturday, so if only those fit it is cancelled instead. This is about moves to another day: a missed task that is re-planned the same day may always take a time later that day, also when it repeats every day.
2. **No pile-ups.** With that setting off, a moved occurrence is still dropped once the next occurrence arrives, so the user never sees two.
3. **Anchored**** tasks never stack.** A missed dose of medicine yesterday is not added to today.
4. **Late marking.** The user can mark a past occurrence as done up to 7 days back. This removes it from moved, waiting or missed. A mark as done can be taken back in the same 7 days. The task then stands where it stood before it was marked: in its slot, on the waiting list, or missed.
5. **Editing a series.** Changing a repeating task asks once: "Only this time" or "This and all later times".

## Daily capacity and day load

A day's capacity has two limits: energy points and number of tasks. A day is full when either limit is reached, because ten light tasks can be as tiring as two heavy ones.

- **Setting it.** The user or helper sets both limits during the first setup, for example 8 energy points and 6 tasks. Each weekday can have its own limits, such as lower on work days.
- **What counts.** Every planned task counts, Anchored tasks included, and so does the energy of busy time. Anchored tasks never move, so they take room first.
- **Load levels.** Huske shows each day as one of three levels: room left (under 80% of both limits), full (80 to 100%), or over (above either limit).
- **Where it shows.** The week view shows the level per day. The today view can show it too if the user has turned that detail on.
- **Over by hand.** The user or helper may plan a day over its limits by hand. Huske then shows the day as over but never moves Anchored tasks or hand-placed tasks off it.
- **Waking hours.** Each day also has waking hours, 08:00 to 22:00 by default. Huske only places tasks inside them, and the end of waking hours is when the day ends.

The capacity review that suggests new limits from real use comes after the trial.

## Automatic re-planning

Huske re-plans a task that was not done and puts it in the nearest free slot where it fits. By default this happens at the end of the day, so tasks do not move around during the day. Only a task that must be done today gets a new time the same day. The slot is by default at the same time of day as before. Tasks that do not fit anywhere go to a waiting list rather than overloading a day.

### When a task is re-planned

- **Fixed-time tasks** that can move follow the user's setting "When a task was missed":
  - **At the end of the day:** the task stays where it is until the user's day ends, then it is re-planned to a later day. Until then the user can still do it and mark it done.
  - **At the end of the day, except tasks that must be done today** (default): as above, but a task whose Done by date is today is re-planned as with "The same day", so it can still be done in time.
  - **The same day:** the task is re-planned when a wait has passed after its time and duration are over. The wait is 30 minutes by default and can be 0. Postponing the reminder counts as still on.
- **Tasks open for the day** stay on today until the user's day ends (default 22:00), then are re-planned.
- **Push the rest of the day** re-plans at once, when the user asks.
- Re-planning runs on the server, so it also happens when the phone is off.

### What is moved

A task is moved only when all of these are true:

- It is still Planned and its slot or day has passed.
- It can move (not Anchored).
- Auto-move is on, both as the user's default and for that task.

Anchored tasks become Missed at the end of the day. Tasks with auto-move off stay on their day, marked "Not moved".

### Finding a slot

A slot fits when all of these hold:

- The day has room for the task's energy and for one more task.
- The time is free for the task's duration: inside waking hours, not in busy time, and not overlapping another fixed-time task or any rest after.
- It is not after the task's Done by date, and not inside its cancel-near-next-repeat window. If only such slots are left, the task is cancelled instead.

Huske looks for a slot in this order, up to 14 days ahead by default. The user or helper can change how far ahead:

1. The nearest slot in the task's preferred time of day, starting later today if that part of the day has not passed. A task first planned at 09:00 looks for mornings.
2. If there is none, the nearest free slot at any time.

A task with preferred time "any" goes straight to the nearest free slot, which can be later today. Open-for-the-day tasks are placed on a day, not at a time.

A missed task that is re-planned at the end of the day looks from tomorrow. One that is re-planned the same day first looks for a free time later today, and goes to a later day if there is none. If it must be done today and nothing is free, it stays where it is until the day ends.

### Which task goes first

When several tasks need a slot, they are placed one at a time in this order:

1. Higher priority first: High, then Normal, then Low.
2. The nearest Done by date.
3. The most times moved already.
4. Lighter tasks before heavier ones, and otherwise in the order they were planned.

### Making room for a more important task

A task may move a less important task out of the way when it cannot otherwise be placed in time. That means it has a Done by date it would miss, or it is High priority and its nearest slot is more than 2 days away.

- Only movable tasks with lower priority can be moved aside, and never tasks placed by hand or tasks on today.
- Huske moves as few tasks as possible, starting with the lowest priority and those without a Done by date.
- A task moved aside is placed again by the same rules, but it cannot move other tasks in turn. This keeps changes small and easy to follow.
- The move history shows "Moved to make room for <task>", and the move can be undone.

### Waiting list

A task that finds no slot within the look-ahead period goes to the waiting list instead of overloading a day.

- The waiting list is always visible from the week view, to the user and to helpers with permission. It shows each task and since when it has waited.
- The helper gets a note when a task enters the waiting list. By default the user is told in the morning note. They can choose a notification or no message instead.
- Every time room appears, waiting tasks are tried again in the order above. Room appears when a task is done, skipped or cancelled, when capacity is raised, or when busy time is paused.
- The user or helper can place a waiting task by hand, or let it go.
- A repeating task in the waiting list is cancelled when its next repeat arrives.
- A task with a Done by date that still does not fit after making room goes on its Done by day, even if that day becomes over, and the user and helper are told.

### Expired tasks

The list of expired tasks holds every task that was not done and that Huske will not try to plan again:

- **Expired:** a task that is still not done when its Done by date has passed. Huske removes it from the plan and from the waiting list. It is never moved automatically again.
- **Cancelled:** a repeat that was dropped because the next repeat was near, or because it was still waiting when the next repeat arrived.

Missed Anchored tasks, such as a missed dose, are not on the list. They are never done later (repetition rule 3) and show in history and statistics.

- Each task on the list shows why it is there (Done by passed, or cancelled because the next repeat was near or had arrived) and its date.
- The list can be filtered by type, priority, reason and date.
- The user, or a helper with permission, can re-plan a task from the list by hand or let it go.
- The user and the helper can each choose how they hear about expired tasks: a notification, a daily summary, a weekly summary, or nothing. Notifications can depend on the task's priority, such as only for High.

### Moved many times

After a task has moved 3 times, Huske asks the user once, without blame: "This one keeps sliding. Keep it, make it smaller, or let it go?" Make it smaller lowers the energy and lets the user rename it. If the user's follow-up level is "none", the question goes to the helper instead, if there is one and they have permission.

## Push the rest of the day, manual moves and history

Push the rest of the day is the one way to re-plan during the day, and it is always the user's choice.

**Push the rest of the day.**

1. The user taps "Push the rest of today" in the today view.
2. One screen shows what happens, such as "4 tasks move to later days. Medicine at 20:00 and the dentist stay." It has one button to confirm and one to cancel.
3. On confirm, every Planned task left today that can move is placed by the re-planning rules above, starting tomorrow. This includes tasks with auto-move off, because the user asked for it directly.
4. Anchored tasks stay, and their reminders still come.
5. A single "Undo" brings all of them back, for as long as it is still the same day.

By default a helper cannot push the user's day. The user can give a helper that permission.

**Manual moves.** The user, or a helper with edit permission, can move any task that can move to any day, including over its capacity. A manual move is logged like any other.

**Undo and move history.** Every move is logged with the old day, the new day, why (automatic, push or by hand) and who did it. The user and permitted helpers can see the full history of a task and undo any move. Undoing an automatic move puts the task back on its old day as Planned, or on today if that day has passed.

**Telling the user.** Moves are silent by default. In settings the user can switch on a short morning note, such as "2 tasks were moved to later days", which opens the list.

**Helper alerts for undone tasks.** A task with "Alert helper if undone" sends its alert once the wait time has passed after its time, such as 2 hours after medicine due at 08:00. The alert is neutral: "Medicine at 08:00 isn't marked done yet." If the user marks it done later, the helper sees that too. Alerts never fire for private tasks.

## Planning approach

The recommendation for V1 is a rule-based planner: it places one task at a time by the rules above. A constraint solver can take over later, using the same rules as its constraints.

Re-planning in Huske is a small, known kind of problem. Fitting tasks into days with energy and count limits is a form of bin packing. Doing it with deadlines and priorities, while changing as little as possible of what is already planned, is called minimal-disruption rescheduling.

| Approach | How it works | Strengths | Weaknesses | Fit |
| --- | --- | --- | --- | --- |
| Rule-based placement | Sort tasks by priority, then earliest Done by date. Place each one in the first slot that fits. Move at most one level of tasks aside | Easy to explain ("moved because…"), predictable, fast, easy to test with trial users | Can miss a better overall plan when many tasks compete | V1 |
| Constraint solver, such as [Google OR-Tools CP-SAT](https://developers.google.com/optimization/cp) or [Timefold Solver](https://github.com/TimefoldAI/timefold-solver) | Rules become hard limits (capacity, busy time, Anchored). Goals become costs (late tasks weighted by priority, number of moves, distance from preferred time). The solver finds the cheapest plan | Better plans with many tasks. Timefold supports pinning, which keeps hand-placed and today's tasks where they are | Harder to explain each move. Needs tuning | Later, if the rules start to conflict |

The rule-based planner fits V1 for three reasons:

- A user has roughly 50 to 150 tasks in a 14-day window, so a simple planner runs in milliseconds.
- Users must be able to see why something moved. A rule-based planner gives a reason for every move.
- Trial feedback will change the rules, and simple rules are quick to change.

Both solvers are open source under the Apache 2.0 licence, so changing later does not lock Huske into a vendor.

## Completion statistics

The user and helpers can see how often tasks get done, both overall and for one repeating task, such as "Teeth brushed 7 of 10 evenings". It is part of V1 because it is the clearest way to see in the trial whether Huske helps.

**What is counted.** Each occurrence counts once, by how it ended:

| Ended as | Counts as |
| --- | --- |
| Done, also when marked late | Done |
| Missed, Cancelled or Expired | Not done |
| Skipped | Left out |
| Still Planned or Waiting | Left out until it ends |

A task that moved twice and was then done counts as one done task. The number of moves is shown next to it.

**What is shown.**

- **Per repeating task:** done out of planned for the chosen period, such as "Teeth brushed 7 of 10 evenings", with how many times it moved.
- **Overall:** done out of planned per week, and split by task type.
- **Periods:** last 7 days, last 30 days, or chosen dates.

**Who sees it.** The user always can, and can hide statistics from their own views. Helpers see them if the user's permissions allow. Private tasks are never in a helper's numbers.

**Tone.** Numbers are shown as plain counts like "7 of 10", not as red marks, streaks or grades. A low number is a reason to adjust the plan, not a failure.

Trends over time, and completion compared with planned energy, come later.

## Worked examples

The two examples follow the trial setups and use made-up tasks. Both users have a capacity of 8 energy points and 6 tasks per day.

### User with PTSD and a helper: pushing a hard afternoon

Tuesday is full, with 8 points across 5 tasks.

| Task | Type | Energy | Status at 15:00 |
| --- | --- | --- | --- |
| Medicine 08:00 and 20:00 | Daily care, alert on | 1 | Morning dose done |
| Psychologist 13:00 | Appointment | 2 | Done |
| Call the bank, done by Friday | Other | 1 | Planned |
| Laundry | Household | 2 | Planned |
| Shopping | Household | 2 | Planned |

At 15:00 the user feels drained and taps "Push the rest of today". The screen says "3 tasks move to later days. Medicine at 20:00 stays." Wednesday already has 4 points and 3 tasks planned.

1. Call the bank goes first because of its Done by date. It lands on Wednesday (5 points, 4 tasks).
2. Laundry goes next. Wednesday reaches 7 points and 5 tasks.
3. Shopping no longer fits on Wednesday (it would make 9 points), so it lands on Thursday.

The 20:00 reminder still comes. If the evening dose isn't marked done by 22:00, the helper gets a neutral alert. Nothing else reaches the helper.

### Autistic user without a helper: a task that keeps sliding

Weekly vacuuming is planned for Saturdays at 10:00, with Normal priority and a 2-day cancel-near-next-repeat setting. Sunday 08:00 to 13:00 is busy time for a family visit, so the whole Sunday morning is taken.

1. Vacuuming isn't done when Saturday ends. Sunday morning is busy, so it moves to Monday at 10:00.
2. This is its third move, because it already slid twice the week before. Huske asks: "This one keeps sliding. Keep it, make it smaller, or let it go?"
3. The user picks Make it smaller, renames it "Vacuum the living room" and sets energy to 1.
4. Saturday evening's teeth brushing isn't marked done. At 22:00 it becomes Missed. It doesn't move, and nobody is alerted. The statistics now read "Teeth brushed 6 of 7 evenings".
5. If the smaller task keeps sliding past Wednesday, the next spot would be within 2 days of next Saturday. Huske cancels it instead and shows "Cancelled, next one is on Saturday".

### Priority and the waiting list

The same user with PTSD has a full week ahead.

1. "Fill in the housing form" is High priority with Done by Friday. On Wednesday evening it is still undone, and Thursday is full.
2. Huske moves Laundry (Normal) from Thursday to make room. The form goes on Thursday morning.
3. Laundry finds room on Saturday.
4. "Sort old photos" (Low) was undone on Tuesday and finds no room within 14 days, so it goes to the waiting list. The helper gets a note, and the user sees it in their morning note.
5. On Sunday the user skips shopping, which frees room. Sort old photos is placed again on Monday.

## Decided questions

Brian answered these on 8 December, and the spec above follows the answers. Placing a task at its preferred time of day was decided on 8 December and is built in above.

1. **When a missed fixed-time task is re-planned:** at the end of the day, except tasks that must be done today, which are re-planned 30 minutes after they should have been finished. The user can also choose the end of the day for all tasks, or the same day for all. (Changed by Brian on 25 December; it was 60 minutes after its time.)
2. **Default waking hours:** 08:00 to 22:00, set per weekday.
3. **How far ahead Huske looks for room:** 14 days by default, and configurable.
4. **Priority or Done by first:** priority comes first. A Done by date can still move lower-priority tasks aside when it would otherwise be missed.
5. **When a High task may move others aside:** when its nearest slot is more than 2 days away.
6. **Cancel near next repeat:** on by default, 2 days.
7. **Telling the user about the waiting list:** in the morning note by default, and configurable. The helper gets a note right away.
8. **A task that keeps sliding:** Huske asks after 3 moves, once per task.
9. **Helper pushing the user's day:** not allowed by default. The user can give a helper that permission.
10. **Marking a task done late:** up to 7 days back.
11. **Task types and busy time:** start with the five types and busy time, and add types only if testers ask.
