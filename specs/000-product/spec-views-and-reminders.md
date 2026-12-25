# Huske spec: user views and reminders (V1)

2026-12-08 · @Brian

This spec defines what the user sees in the phone app (iPhone and Android), how Huske reminds them, and how much it asks of them. It covers groups 3, 4 and 5 of the [feature structure](https://claude.ai/artifact/RK3tbB9Pm35CLaKLo9QSkt), starting from the accepted [mockups](https://claude.ai/artifact/QE9dcYocYGGGGBMCs2BkYS). It builds on the reviewed specs for [tasks and re-planning](spec-tasks-and-replanning.md) and [helpers](spec-helpers.md).

Brian reviewed this spec on 8 December 2026. It is the agreed basis for building the user app in V1.

> Copied from the reviewed Claude Doc https://claude.ai/artifact/BXmGtwB8yfgbGcnbipGpdq on 2026-12-09. "Huske" is the earlier working name of Stow.

Three principles shape the user app:

- **As little as possible on screen.** Each view shows only what the user has chosen to see. The next task view is the calmest of all.
- **One tap for the common things.** Done, postpone and push the rest of the day each take one tap plus at most one confirm.
- **Huske asks, the user decides how often.** Every question and summary follows the user's chosen follow-up level.

## Navigation

The app has three views, Next, Today and Week, in a bottom bar. A plus button adds a task, and a settings button sits in the top corner.

- **Start view.** The user picks which view the app opens on. The default is Next.
- **Hiding views.** The user can hide Today, Week or both. With only Next left, the bottom bar disappears and the app is a single calm screen.
- **Settings** hold detail settings, reminders, follow-up level, capacity, busy time, helpers and privacy.

## Next task view

The next task view shows one task and two buttons: Done and Postpone. Everything else is optional.

**What it shows.** The title in large text, and when the task is due, such as "08:00" or "Today". Anchored tasks show the anchor icon. Energy and a small "Then: <next task>" line can be turned on.

**Which task is next.** Huske picks it in this order:

1. A fixed-time task due now or within 30 minutes, or one whose time has passed and is still in its grace period.
2. Otherwise, the task open for the day with the highest priority, then in planned order.
3. If a fixed-time task is coming later today and there is nothing open, it shows that task with its time.

**Buttons.**

- **Done** marks the task done. The next task slides in.
- **Postpone (Udsæt)** opens three choices: Later today, Another day, or Skip this time. Later today postpones by 15 minutes, 30 minutes, 1 hour, or until the user picks a time. Another day lets Huske re-plan it at once. Anchored tasks only offer Later today and Skip.

**When nothing is left.** The view says "Nothing more today" with a calm image. A short count, such as "5 done today", can be turned on.

## Today view

The today view shows the whole day as a list or as a calendar, with a switch at the top. The list is the default, and the calendar can be turned off in settings.

**List.** Tasks are grouped in this order:

1. **Now:** the task the next task view would show.
2. **At set times:** the rest of today's fixed-time tasks, in time order.
3. **Any time today:** tasks open for the day, by priority and then planned order.
4. **Done:** folded away, with a count such as "Done (4)".

Each task sits on its own card, so it is clear that it can be tapped. It has a round tick to mark it done and a Move button to choose another day. An Anchored task has only the tick. Swiping a row shows Postpone.

**Taking a tick back.** A ticked task stays in its place for 5 seconds, and pressing the tick again takes it back. Then it moves to Done. Pressing the tick of a task in Done takes it back too, and the task jumps back to where it was.

**Calendar.** A timeline of the user's waking hours. Busy time shows as grey blocks with its rest time shaded. Fixed-time tasks sit at their time, and tasks open for the day sit in a strip at the top. Tapping an empty slot adds a task there.

**Other days.** Arrows by the date go one day back or forward at a time: back as far as a task can be marked late (7 days by default), and forward as far as Huske plans ahead. On any other day an "I dag" button leads straight back to today. On an earlier day the user sees what was done and what was not marked, and can mark a task done, take a tick back, skip it or move it to today or later. Today itself shows only today's tasks.

**Earlier today.** A task whose time today is over and that is not marked stands in a group at the top. The group is folded and shows only the number of tasks, so it does not blame. The user can open it to see what was missed and catch up. By default the tasks stay there until the day ends, and then those that can move are re-planned. A task that must be done today gets a new time the same day.

**Push the rest of today.** A button at the bottom of both list and calendar, as in the tasks spec. It is hidden when nothing is left that can move.

**Load.** If the user turns it on, a thin bar under the date shows the day's load as room left, full or over.

## Week view

The week view shows today and the next 6 days, one row per day, so the user can see at a glance which days are full.

- **Each day** shows its name, the number of tasks, and its load as room left, full or over. Birthdays show by name, because they are easy to forget and nice to see coming.
- **Tapping a day** opens that day in the same layout as the today view.
- **Each task** sits on its own card, with a round tick to mark it done and a Move button, as in the today view. An Anchored task has only the tick.
- **Dragging a task** to another day moves it by hand. Anchored tasks resist, and Huske asks whether to unanchor them first.
- **Waiting list.** A line at the bottom, such as "Waiting (2)", opens the waiting list. From there the user can place a task on a day, or let it go. The line is hidden when the list is empty.
- **Expired list.** A line below it, such as "Expired (3)", opens the list of expired tasks (Done by passed or cancelled repeats, see the tasks spec). It can be filtered by type, priority, reason and date. From there the user can re-plan a task by hand, or let it go. The line is hidden when the list is empty.
- **Moved tasks.** A small mark shows tasks that Huske moved, if the user has turned that on. Tapping it shows where the task came from and offers Undo.

## Detail settings

Each view has its own on/off switches for details, and the defaults keep every view sparse. The settings screen shows a live preview of the view while the user flips switches. A helper with Full support can change them too.

| Detail | Next | Today | Week |
| --- | --- | --- | --- |
| Time of the task | On | On | Off |
| Anchor icon | On | On | On |
| Energy per task | Off | Off | Off |
| Priority mark | Off | Off | Off |
| "Then: next task" line | Off | Not used | Not used |
| Done count | Off | On | Off |
| Day load | Not used | Off | On |
| Tasks per day | Not used | Not used | On |
| Busy time | Not used | On | Off |
| Moved mark | Off | Off | Off |
| Task note | Off | Off | Not used |

## Task actions and adding a task

Adding a task takes one short screen, and everything beyond title and day is optional.

**Adding a task.**

1. The plus button opens a sheet with the keyboard ready for the title. iOS dictation works here as in any text field.
2. Below the title are day chips: Today, Tomorrow, or Pick a day. Today is preselected.
3. Five type icons sit in one row. Picking one fills in its defaults, as in the tasks spec.
4. "Add time" and "More" reveal the other fields, such as repeats, priority, energy and private.
5. Save adds the task. Recently used titles are offered as the user types.

**Actions on a task.** Tapping a task opens a sheet with:

- **Done** and **Postpone**, as in the next task view.
- **Edit**, which for repeating tasks asks "Only this time" or "This and all later times".
- **Anchor** or **Unanchor**, and **Make private** or **Make shared**.
- **History**, showing every move with Undo.
- **Delete**, at the bottom.

Every button has an icon beside its word, and Done stands out. Buttons that act at once ask first: Delete, Anchor or Unanchor, and Make private or Make shared. Done does not ask.

**Undo.** After Done, Skip or Delete, a small Undo button shows for 5 seconds.

## Reminders

In V1 reminders are phone notifications (iPhone and Android) with Done and Postpone buttons, the same words as in the app. Tasks open for the day are bundled so the user is not flooded.

| Reminder | When | Buttons |
| --- | --- | --- |
| Fixed-time task | At its time, or 5, 15, 30 or 60 minutes before if set on the task | Done, Postpone |
| Gentle repeat | Once more 15 minutes later if there is no answer, until the grace period ends. The number of repeats can be 0 to 3 | Done, Postpone |
| Tasks for the day | One notification at a time the user picks, default 10:00, such as "3 things for today" | Open |
| Own reminder for an open task | Optional, at a time set on that task | Done, Postpone |
| Birthday | In the morning of the day | Open |

**Postpone.** Postpones the reminder by 15 minutes, 30 minutes or 1 hour. Postponing keeps the task on its slot, so re-planning on the same day waits until the grace period has passed after the last postponed time.

**Lock screen.** Titles show by default. Private tasks show only "A private task". The user can hide all titles, so every reminder reads "Huske: time for a task".

**Getting through Focus modes.** Anchored daily care tasks, such as medicine, can be marked time-sensitive so they get through the iPhone's Focus modes or Android's Do Not Disturb, if the user allows it. On iPhone that means allowing time-sensitive notifications for the app; on Android it means letting the app's anchored-reminder channel through Do Not Disturb (for example as a priority channel).

**Sound.** The default sound, vibrate only, or silent, chosen by the user.

**Apple Watch.** Notifications appear on a paired watch with the same buttons, as iOS does by default. A watch app comes later.

**Without network.** Reminders are scheduled on the phone itself, so they arrive even offline. The phone catches up with re-planning when it is back online.

**Waking hours.** Apart from fixed-time tasks the user placed outside them, no reminders come outside waking hours.

## Follow-up levels and check-ins

The user picks one of three follow-up levels, and the default is Light. The level decides which notes and questions Huske sends. Reminders for tasks are not affected.

| Note or question | None | Light | Daily |
| --- | --- | --- | --- |
| Morning note: tasks moved, new in the waiting list, today's count | No | Only when something changed | Every morning |
| "Did you go to the appointment?" the next morning | Shown quietly in the today view, no notification | Yes | Yes |
| "This one keeps sliding" after 3 moves | Goes to the helper, if allowed | Yes | Yes |
| End-of-day question about energy | No | No | Yes |

**Morning note.** It comes at the start of waking hours and fits in one notification, such as "2 tasks moved to later days. 1 is waiting for room." Tapping it opens the week view.

**End-of-day question.** "How did today feel compared with the plan?" with three answers: Lighter, About right, Heavier. It comes an hour before waking hours end, takes one tap, and can be ignored. The answers feed the capacity review that comes after the trial.

Every question can be dismissed without answering, and Huske never asks the same question twice.

## Later

- **Simplified visual mode** with ARASAAC pictograms, for children and users who prefer pictures.
- **Widgets** on the lock screen and home screen, and a Control Center button for Done.
- **Apple Watch app** with haptic patterns that differ by task type.
- **SMS reminders** for users without a smartphone at hand.
- **Morning energy check-in** that lightens the day's plan on a low day.
- **Printable day and week plans** on paper.
- **The user app on web.**

## Decided questions

Brian accepted all suggested answers on 8 December.

1. **Start view.** Suggested: Next, changeable by the user.
2. **Postpone choices.** Suggested: 15 minutes, 30 minutes and 1 hour.
3. **Gentle repeat of a fixed-time reminder.** Suggested: once, 15 minutes later.
4. **Time of the daily bundle for open tasks.** Suggested: 10:00, changeable.
5. **Default follow-up level.** Suggested: Light.
6. **Titles on the lock screen.** Suggested: shown by default, with private tasks always neutral and an option to hide all.
7. **Are the detail defaults sparse enough?** Suggested: yes for the trial, adjusted per tester at setup.
8. **End-of-day energy question only at the Daily level.** Suggested: yes, so Light stays quiet.
