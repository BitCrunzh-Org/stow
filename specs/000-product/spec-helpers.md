# Huske spec: helpers (V1)

2026-12-08 · @Brian

This spec defines how a helper connects to a user, what they may see and do, and how Huske alerts them, for the V1 trial. In V1 each user has at most one helper, and the helper works in a web app. It builds on the reviewed [tasks and re-planning spec](spec-tasks-and-replanning.md).

Brian reviewed this spec on 8 December 2026. It is the agreed basis for building helper features in V1.

> Copied from the reviewed Claude Doc https://claude.ai/artifact/5eEZesLvr6DNZEfay4CcyP on 2026-12-09. "Huske" is the earlier working name of Stow.

Four principles shape every rule below:

- **Huske is the user's tool.** A helper supports the user and never controls them without consent.
- **The user decides.** An adult user approves every permission and can reduce or remove it at any time, without asking.
- **Nothing is hidden from the user.** The user can always see what the helper sees and what the helper did.
- **No blame.** Alerts and statistics describe what happened, never who failed.

## Connecting and ending

The user always starts the connection, and either side can end it at any time.

**Connecting.**

1. In the app the user opens Helpers and taps Invite a helper.
2. Huske shows a link and a 6-digit code, valid for 48 hours. The user chooses a permission preset to offer, such as Support.
3. The helper opens the link on the web and creates an account with an email and a nickname.
4. The helper sees the offered permissions in plain words. They can accept them or ask for more or fewer.
5. If the helper asked for changes, the user sees the request in the app and approves, adjusts or declines it.
6. Both see that they are connected, and the helper view opens.

**Setting up together.** In the trial the helper sets up the first tasks with the user. During setup the user can give the helper temporary setup rights: adding and editing tasks, capacity, waking hours and busy time. These rights end when the user taps Setup done, or after 24 hours at the latest. The helper then has only the chosen preset.

**Pausing.** The user can pause a helper's access for a period, such as a week. During a pause the helper sees nothing and gets no alerts. The helper is told only that access is paused, not why.

**Ending.**

- The user can remove a helper at any time, with no approval needed. Access ends at once.
- The helper can leave at any time.
- The other side gets a neutral note: "Your connection with <nickname> has ended."
- Tasks the helper created stay with the user. Alerts to the helper stop.

## Permissions

There are four presets, from See only to Full support. The user picks a preset and can then switch single permissions on or off.

| Permission | See only | Support | Co-planner | Full support |
| --- | --- | --- | --- | --- |
| See the plan, load and the user's view | Yes | Yes | Yes | Yes |
| See statistics, move history and the waiting list | Yes | Yes | Yes | Yes |
| Get alerts | No | Yes | Yes | Yes |
| Add tasks | No | Yes | Yes | Yes |
| Edit and delete tasks | No | Only tasks they added | All | All |
| Move tasks and place waiting tasks | No | No | Yes | Yes |
| Answer "keeps sliding" questions | No | Yes | Yes | Yes |
| Mark tasks done or skipped | No | No | No | Yes |
| Change capacity, waking hours and busy time | No | No | No | Yes |
| Change the user's settings, such as follow-up level | No | No | No | Yes |
| Push the user's day | No | No | No | No, but the user can turn it on |

**Rules for permissions.**

- The default offered preset is Support.
- The user can reduce any permission at any time, and it takes effect at once. The helper is told what changed.
- The helper can ask for more. The user approves or declines in the app. A helper can never grant themselves anything.
- **Ask me first.** The user can choose to approve each task the helper adds before it appears in the plan.
- **Never allowed for a helper:** seeing what private tasks contain, changing permissions, deleting the account or exporting the user's data.

## Helper view

The helper view is a web app with six areas, and it opens on Attention so the helper sees first what may need them. It starts from the helper screen in the [mockups](https://claude.ai/artifact/QE9dcYocYGGGGBMCs2BkYS). Buttons for actions the helper has no permission for are hidden, not greyed out.

| Area | What the helper sees and does |
| --- | --- |
| Attention | Open alerts, tasks in the waiting list, tasks that keep sliding, and tasks marked "tell the helper" if not done. Each item can be marked Handled |
| Plan | Today and the week with more detail than the user sees: energy, load against capacity, status, anchor icons and moved marks |
| User's view | The user's screens exactly as they look on the phone, with the user's own detail settings |
| Statistics | Completion overall and per repeating task, as in the tasks spec |
| Tasks | All tasks and repeating series. Add and edit tasks within the helper's permissions |
| Connection | The permissions the helper has now, a button to ask for more, pause status, and Leave |

## Alerts to the helper

A helper gets an alert only when a task's settings or the user's choices ask for one. All alerts are worded as facts, not failures.

| Alert | Sent when | Example text |
| --- | --- | --- |
| Late | A task with Alert helper if late is not done when the wait time has passed | "Medicine at 08:00 isn't marked done yet." |
| Not done | The user confirms a task was not done, and its If not done setting is Tell the helper | "The dentist on Tuesday didn't happen. It may need rebooking." |
| Waiting list | A task goes to the waiting list | "Sort old photos is waiting for room in the plan." |
| Done by at risk | A task could not be placed before its Done by date | "Housing form (done by Friday) is on Friday, which is now over capacity." |
| Keeps sliding | A task has moved 3 times and the user's follow-up level is None | Asks the helper: keep it, make it smaller, or let it go? |

**How alerts arrive.**

- In the helper view, under Attention, always.
- As email and as browser notifications, each of which the helper can turn on or off.
- Email and notifications only say "Something in <nickname>'s plan may need you" with a link. The details are shown only after the helper logs in, so no task text ends up in an inbox.
- The helper can choose each alert at once, or one summary a day.
- **Quiet hours.** The helper sets quiet hours, 22:00 to 07:00 by default. Alerts in that time wait until morning.

**When an alert closes.** If the user marks the task done later, the alert updates to "Done at 10:35" and closes itself. The helper can also mark it Handled.

## Transparency and privacy for the user

The user can always see what their helper can see and what the helper has done. The content of private tasks stays invisible to the helper. Only their share of each day's load shows.

**What the user can see about their helper.** The Helpers screen in the app shows:

- Who the helper is, their current permissions, and when they were last active.
- **See what <helper> sees:** a preview of the helper view, limited to what the permissions allow.
- **Activity:** every change the helper made, such as "Added Shopping", "Moved Laundry to Thursday" or "Marked Medicine done".
- **Alerts sent:** every alert the helper received about the user, with the same text the helper saw.

In the plan, tasks the helper added are marked "Added by <helper>". The move history shows "Moved by <helper>".

**Private tasks.**

- A helper never sees a private task's title, time, type or note.
- The helper does see that a day's load includes hidden tasks, because they could work it out anyway from missing room. The day shows its total and the hidden part, such as "7 of 8 points, 2 from private tasks". Being open about it is more honest than a gap the helper has to guess at.
- Private tasks are left out of the statistics the helper sees.
- If the helper places a task on a day that is full because of private tasks, Huske says "This day is full, partly from private tasks" and suggests another day.

**Data kept about helpers.** A helper account holds only an email and a nickname. The helper sees the user's nickname, never their email.

## Later

These build on the V1 rules and are not needed in the first trial.

- **Several helpers per user**, such as a parent and a contact person, each with their own permissions. Each task can name which helpers get its alerts.
- **One helper with several users**, such as a contact person, with a list of users in the helper view.
- **Children.** A parent creates the child's account and controls the helper permissions until the child turns 13 by default. Then control passes to the child all at once, after a notice 30 days before.
- **A helper app** for iPhone and Android, with push notifications.
- **Encouragement from the helper**, such as a thumbs up on a done task, if testers want it.
- **Key sharing for recovery**, only if optional end-to-end encryption for private tasks is added.

## Worked example: a user with PTSD and a helper

This follows the first trial week with made-up tasks.

1. **Monday evening, setup.** The user invites the helper with the Support preset and temporary setup rights. Together they add 12 tasks, set capacity to 8 points and 6 tasks, and add the weekly psychologist on Thursdays. The user taps Setup done, and the helper is back to Support.
2. **Tuesday, late medicine.** Medicine at 08:00 has Alert helper if late with a 2-hour wait. At 10:00 the helper gets an email: "Something in <nickname>'s plan may need you." After logging in they see "Medicine at 08:00 isn't marked done yet." At 10:35 the user marks it done, and the alert closes itself.
3. **Friday morning, missed appointment.** Huske asks the user whether they went to the psychologist on Thursday. The user answers no. The task's If not done is set to Tell the helper, so the helper gets "The psychologist on Thursday didn't happen. It may need rebooking." The helper calls the clinic and marks the alert Handled.
4. **A private task.** The user adds a private task "Call my sister" on Friday. The helper sees nothing of what it is. In the helper view Friday shows "7 of 8 points, 2 from private tasks".
5. **Sunday, a pause.** The user wants a quiet week and pauses the helper for 7 days. The helper sees "Access paused until next Sunday" and gets no alerts. In the app the user can still see every alert and change from the week under Activity.

## Decided questions

Brian approved these answers on 8 December, with one change to question 9.

1. **Default preset when inviting.** Suggested: Support.
2. **Are the four presets and their contents right?** Suggested: yes for the trial, and adjust after feedback.
3. **Who may mark tasks done for the user?** Suggested: only Full support, for helpers who live with the user.
4. **Ask me first for tasks a helper adds.** Suggested: off by default, and the user can turn it on.
5. **How long temporary setup rights last.** Suggested: until Setup done, at most 24 hours.
6. **Alert channels in V1.** Suggested: the helper view, email and browser notifications. SMS and a helper app come later.
7. **Quiet hours.** Suggested: 22:00 to 07:00 by default, and no alert breaks them in V1.
8. **Is the user told when their helper gets an alert?** Suggested: no notification, but every alert is listed under Activity.
9. **Private tasks in the helper's load.** The day's load includes them, and the helper sees how much comes from private tasks, but not what they are.
