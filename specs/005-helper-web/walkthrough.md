# Slice 005 walk-through: the helper web app (AC-46)

The owner runs this before the trial, with a phone, a computer and two email
addresses. It follows *Helpers* "Worked example". Agents write and update this
file; only the owner fills in the results. Tick each step, and write what you
saw under **Notes** when it differs from what is expected.

Date: ____________ Phone / Android: ____________ Computer / browser: ____________

## What to know first

- Keep `/helper` to yourself until `specs/trial-readiness.md` is filled in.
  Play both people on your own devices.
- **Update the server and the app on the phone together.** An app older than
  the server cannot read moves made by a helper.
- Browser notifications come only while the web app is open (OQ-3).
- Alerts wait during quiet hours, 22:00 to 07:00 by default. Run steps 9 to 13
  in the daytime, or choose "Ingen stille timer" under **Forbindelse**.
- **Not built, so expect these to be missing:**
  - Actions on a task are not in "Brugerens visning"; it is only for looking.
  - The calendar in "Brugerens visning" shows only when the helper may change
    capacity or settings.
  - In "Brugerens visning" with very large text, some words in Week break in
    the middle. The phone does the same.

## Before you start

1. Update the server from `main` (`infra/README.md` "Updating") and install the
   newest debug build on the phone.
2. Sign in on the phone with the first address. This is **the user**.
3. Have the second address ready on the computer. This is **the helper**.

The names below are examples: the user is called Sara and the helper Mette.

## Steps

### Setting up (worked example 1)

| # | Step | Expected | Result |
| - | - | - | - |
| 1 | Phone: **Indstillinger > Hjælpere > Invitér en hjælper**. Leave "Støtte" chosen and press **Lav invitation**. | A link and a 6-digit code, with the time they expire (48 hours). | ☐ |
| 2 | Computer: open the link, and sign in with the second address. Open the mail's link in the same browser. | The page asks for the code. Nothing about Sara shows before the code is right. | ☐ |
| 3 | Type a wrong code once, then the right one. | A calm message first. Then Sara's name and what the helper will be allowed to do. | ☐ |
| 4 | Press **Sig ja**. | Both see that they are connected. The web app opens on **Opmærksomhed**. | ☐ |
| 5 | Phone: under **Hjælpere**, press **Giv lov i 24 timer**. | Computer: **Forbindelse** shows "Hjælp til opsætning" and when it ends. | ☐ |
| 6 | Computer: add some tasks in **Opgaver**, and set capacity to 8 points and 6 tasks. On the phone, add an anchored weekly "Psykolog" of type **Aftale** on Thursdays, with "Hvis det ikke bliver til noget" set to **Fortæl hjælperen**. | Each side shows the other's changes within a minute. Tasks from the helper are marked with the helper's name on the phone. | ☐ |
| 7 | Phone: press **Opsætning færdig**. | Computer: the helper can no longer change capacity. Only the "Støtte" permissions are left. | ☐ |

### Late medicine (worked example 2)

| # | Step | Expected | Result |
| - | - | - | - |
| 8 | Computer: in **Forbindelse > Dine beskeder**, turn on mail and browser notifications, press **Tillad i denne browser**, and choose "Hver besked med det samme". | The browser asks for permission when you press the button, not before. | ☐ |
| 9 | Phone: add "Tag medicin", anchored, a few minutes from now, and set "Besked til hjælperen, hvis opgaven ikke er markeret" to **Efter 15 minutter**. Do not mark it. | 15 minutes after its time, the helper gets a mail and a browser notification: "Noget i Saras plan har måske brug for dig". Neither says what it is about. | ☐ |
| 10 | Computer: follow the mail's link. | **Opmærksomhed** says "Tag medicin kl. … er ikke markeret som udført endnu." | ☐ |
| 11 | Phone: mark the task done. | The alert closes by itself and says "Udført kl. …". | ☐ |

### A missed appointment (worked example 3)

| # | Step | Expected | Result |
| - | - | - | - |
| 12 | Phone: leave "Psykolog" unmarked on its day. The next morning, answer **Nej** to "Var du til Psykolog?". | The question comes once. | ☐ |
| 13 | Computer: open **Opmærksomhed** and press **Håndteret**. | It said that Psykolog "blev ikke til noget" and may need a new time. After Håndteret it is off the list, and the plan is unchanged. | ☐ |

### A private task (worked example 4)

| # | Step | Expected | Result |
| - | - | - | - |
| 14 | Phone: add "Ring til min søster" for tomorrow, with **Privat** on. | Computer: **Plan** shows the day's points with "fra private opgaver". The title is nowhere: look in Plan, Opgaver, Statistik, Opmærksomhed and Brugerens visning. | ☐ |
| 15 | Phone: turn **Privat** on for a task the helper could see. Turn it off again. | It disappears from the helper's page within a minute, and comes back. | ☐ |

### What the helper may do

| # | Step | Expected | Result |
| - | - | - | - |
| 16 | Phone: change the helper's permissions so that they can move tasks and mark them done. | Computer, without reloading: the page says what changed, and the buttons are there. | ☐ |
| 17 | Computer: move a task to another day, and undo it. Move one to a full day. | The move shows on the phone with the helper's name. On the full day, Stow says so first and suggests a day with room. | ☐ |
| 18 | Computer: open an anchored task. | There is no way to move it, other than changing its day or time in its form when the helper may edit that task. | ☐ |
| 19 | Phone: turn on **Spørg mig først**. Computer: add a task. | It waits as "Venter på godkendelse", and comes into the plan when the user presses **Godkend**. | ☐ |
| 20 | Computer: open **Brugerens visning** beside the phone. | The same Næste, I dag and Uge as on the phone, without the private tasks. Nothing in it can be changed. | ☐ |
| 21 | Phone: **Hjælpere > Se hvad Mette ser**. | The same as on the computer. | ☐ |

### A pause and the end (worked example 5)

| # | Step | Expected | Result |
| - | - | - | - |
| 22 | Phone: **Hold pause** for 7 days. | Computer: only "Adgangen er på pause indtil …", with no reason. A late task gives no alert. | ☐ |
| 23 | Phone, during the pause: open **Aktivitet** and **Sendte beskeder**. | Everything the helper changed, and every alert with the text the helper saw. | ☐ |
| 24 | Phone: **Slut pausen nu**. | The plan is back on the computer. Alerts missed in the pause do not come. | ☐ |
| 25 | Phone: **Fjern hjælperen**. | Access ends at once. The computer says that the connection has ended. The helper's tasks stay in the plan, and Aktivitet can still be read. | ☐ |

### The page itself

| # | Step | Expected | Result |
| - | - | - | - |
| 26 | Computer: use the page with the keyboard only (Tab, Enter, Escape). | Every button can be reached, and you can see where you are. | ☐ |
| 27 | Turn on a screen reader (Narrator, NVDA or VoiceOver) and go through Plan and the task form. | Every button and field is read with a name that makes sense. | ☐ |
| 28 | Zoom the browser to 200 %. Open the page on a phone as well. | Everything can be read and reached. | ☐ |
| 29 | Open the page in the browsers you expect helpers to use, Safari included. | It works, or a plain page says which browsers do. | ☐ |
| 30 | Read every new text, on the phone, in the web app and in the mails. | Plain Danish, no blame. | ☐ |

## Notes

_Write here what didn't match, with the step number._

## Result

☐ Good enough for the trial ☐ Needs fixes (listed above)
