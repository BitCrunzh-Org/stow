// detekt does not see that a parameter is used inside js("…").
@file:Suppress("TooManyFunctions", "UnusedParameter") // Each does one thing to the stand-in or reads one from it.
@file:OptIn(ExperimentalWasmJsInterop::class)

package app.stow.helperweb

import kotlin.js.ExperimentalWasmJsInterop

/** A `Notification` that shows nothing and notes what is done with it, and the same for `window.focus`. */
internal fun replaceNotification(): Unit =
    js(
        """{
        const notes = { asked: 0, answer: 'default', shown: [], pressed: [], throws: false };
        globalThis.stowNotes = notes;
        globalThis.stowRealNotification = globalThis.Notification;
        globalThis.stowRealFocus = window.focus;
        window.focus = () => { notes.pressed.push('focus'); };
        globalThis.Notification = class extends EventTarget {
            static permission = 'default';
            static requestPermission() {
                notes.asked++;
                return Promise.resolve().then(() => {
                    globalThis.Notification.permission = notes.answer;
                    return notes.answer;
                });
            }
            constructor(title, options) {
                super();
                if (notes.throws) throw new TypeError('Illegal constructor');
                this.title = title;
                this.options = options || {};
                this.onclick = null;
                this.addEventListener('click', (event) => { if (this.onclick) this.onclick(event); });
                notes.shown.push(this);
            }
            close() { notes.pressed.push('close'); }
        };
    }""",
    )

internal fun restoreNotification(): Unit =
    js("{ globalThis.Notification = globalThis.stowRealNotification; window.focus = globalThis.stowRealFocus; }")

internal fun removeNotification(): Unit = js("{ delete globalThis.Notification; }")

internal fun setPermission(says: String): Unit = js("{ globalThis.Notification.permission = says; }")

internal fun answerWith(answer: String): Unit = js("{ globalThis.stowNotes.answer = answer; }")

internal fun throwWhenMade(): Unit = js("{ globalThis.stowNotes.throws = true; }")

internal fun timesAsked(): Int = js("globalThis.stowNotes.asked")

internal fun timesShown(): Int = js("globalThis.stowNotes.shown.length")

internal fun shownTitle(): String = js("String(globalThis.stowNotes.shown.at(-1).title)")

/** What the last notification has as [name]; empty for nothing. */
internal fun shownOption(name: String): String = js("String(globalThis.stowNotes.shown.at(-1).options[name] ?? '')")

internal fun press(): Unit = js("{ globalThis.stowNotes.shown.at(-1).dispatchEvent(new Event('click')); }")

/** What a press has done, in alphabetical order, as the order is free. */
internal fun pressed(): String = js("globalThis.stowNotes.pressed.slice().sort().join(' ')")
