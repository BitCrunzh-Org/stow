# Slice 004 walk-through: reminders on the phone (AC-25)

The owner runs this on both phones before the trial. Agents write and update
this file; only the owner fills in the results. Tick each step, and write what
you saw under **Notes** when it differs from what is expected.

Date: ____________ Android phone / version: ____________ iPhone / iOS: ____________

## What is and isn't ready

- **Android:** scheduling, channels, exact alarms, Done and Postpone from the
  notification, reboot and time-zone handling (T-13).
- **iPhone:** needs T-15 (built on macOS). Skip the iPhone column until it is
  merged.
- **Not built yet, so expect these to fail or be missing:**
  - Tapping a reminder opens the app on its start view, not on the task's
    sheet or Today (AC-15 follow-up).
  - Done or Postpone pressed while the app is closed is saved on the phone and
    sent the next time the app syncs. Background sync is T-14 and waits for
    ADR-0015.
  - The morning note and the appointment question are not sent as
    notifications yet (no task plans them in slice 004). The appointment
    question shows as a card in Today.

## Before you start

1. Install the debug build from CI (Android) and sign in.
2. In **Indstillinger > Påmindelser** leave everything at its default:
   sound "Standardlyd", "Vis titler på låseskærmen" on, one gentle repeat, daily bundle ("Samlet påmindelse om dagens opgaver") at 10:00.
3. Have a second task-free hour on the day you test.

## Steps

| # | Step | Expected | Android | iPhone |
| - | - | - | - | - |
| 1 | Add a task with a time 10 minutes from now, "Påmindelse: 5 minutter før". Wait. | When the first reminder is due, Android asks for notification permission after a short explanation (Android 13+). On Android 14+ it also asks for exact alarms. Accept both. | ☐ | ☐ |
| 2 | Wait until 5 minutes before the task's time. | One notification with the task's title, **Færdig** and **Udsæt**. It makes a sound. | ☐ | ☐ |
| 3 | Lock the phone, turn on flight mode, and press **Færdig** on the lock screen. | The notification goes away and no gentle repeat follows. When you open the app, the task is done. When the network is back, it stays done after a sync. | ☐ | ☐ |
| 4 | Add another task 10 minutes from now. When it rings, press **Udsæt**. | The notification changes to **Om 15 minutter**, **Om 30 minutter** and **Om 1 time**. Pick 15 minutes: it rings again 15 minutes later. | ☐ | ☐ |
| 5 | Let a reminder ring and do nothing. | One gentle repeat 15 minutes later, then nothing more. (Set "Blide gentagelser" to 2 and it repeats twice.) | ☐ | ☐ |
| 6 | Add three tasks with no time for today. Move the daily bundle ("Samlet påmindelse tidligere / senere") to a time just ahead. | One notification "3 ting i dag" with **Åbn** only. | ☐ | ☐ |
| 7 | Turn on "Påmind mig om opgaver uden tidspunkt". | Each of those tasks gets its own notification in a free half hour, highest priority first. The tasks keep no time in Today. | ☐ | ☐ |
| 8 | Mark a task **Privat** and give it a time soon. | The notification reads "En privat opgave". | ☐ | ☐ |
| 9 | Turn off "Vis titler på låseskærmen" and let another reminder ring. | It reads "Stow: tid til en opgave". No note text shows anywhere. | ☐ | ☐ |
| 10 | Set sound to "Kun vibration", then "Lydløs", and let a reminder ring each time. | Vibrates only, then silent. | ☐ | ☐ |
| 11 | Mark a task done in the app before its reminder is due. | No notification for it. | ☐ | ☐ |
| 12 | Move a task to a later time in the app. | The reminder comes at the new time, not the old one. | ☐ | ☐ |
| 13 | Schedule a reminder 10 minutes ahead, then restart the phone. | It still rings on time (Android). | ☐ | n/a |
| 14 | Schedule a reminder, then change the phone's time zone. | It rings at the task's time in the new zone. | ☐ | ☐ |
| 15 | Turn on Do Not Disturb. Make an Anchored daily care task (e.g. medicine) and turn on "Lad forankret daglig omsorg komme igennem Fokus og Forstyr ikke". | Its reminder still comes through. A normal task's reminder stays quiet. (Android may also need the channel allowed in system settings.) | ☐ | ☐ |
| 16 | Android 14+: refuse exact alarms in system settings. | Settings show a calm note that reminders can come a little late. Reminders still arrive. | ☐ | n/a |
| 17 | Close the app completely and wait for a reminder. | It still rings. | ☐ | ☐ |
| 18 | Read every new screen and notification. | Plain Danish, no blame. Screen reader (TalkBack / VoiceOver) reads every button. | ☐ | ☐ |

## Notes

_Write here what didn't match, with the step number._

## Result

☐ Good enough for the trial ☐ Needs fixes (listed above)
