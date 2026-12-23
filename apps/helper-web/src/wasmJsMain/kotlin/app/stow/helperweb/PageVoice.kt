@file:OptIn(ExperimentalWasmJsInterop::class)

package app.stow.helperweb

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsArray
import kotlin.js.toList

/**
 * The controls in Compose's hidden copy of the page for screen readers (`#cmp_a11y_root`, inside a shadow
 * root), in page order; empty while there is no copy. While a dialog is open, what lies behind
 * it is left out.
 */
internal fun controlsOnPage(): List<PageControl> =
    controlElements().toList().map {
        PageControl(PageRect(it.left, it.top, it.width, it.height), it.role, it.name)
    }

/**
 * Puts [text] in the page's live region, which screen readers read aloud. It can hold a task title, so it is
 * set as text and goes nowhere else. Each call adds a new element, so that the same words twice are read twice.
 */
internal fun say(text: String) {
    prepareToSay()
    putInLiveRegion(text)
}

/** Makes the live region if it is missing. Screen readers read changes only in one that was there before. */
internal fun prepareToSay(): Unit =
    js(
        """{
        if (document.getElementById('stow-voice')) return;
        const region = document.createElement('div');
        region.id = 'stow-voice';
        region.setAttribute('aria-live', 'polite');
        region.style.cssText =
            'position:fixed;left:0;top:0;width:1px;height:1px;overflow:hidden;clip-path:inset(50%);white-space:nowrap';
        document.body.appendChild(region);
    }""",
    )

@Suppress("UnusedParameter") // used in js("…")
private fun putInLiveRegion(text: String): Unit =
    js(
        """{
        const words = document.createElement('div');
        words.textContent = text;
        document.getElementById('stow-voice').replaceChildren(words);
    }""",
    )

private external interface ControlElement : JsAny {
    val left: Double
    val top: Double
    val width: Double
    val height: Double
    val role: String
    val name: String
}

private fun controlElements(): JsArray<ControlElement> =
    js(
        """{
        const copyIn = (root) => {
            const found = root.querySelector('#cmp_a11y_root');
            if (found) return found;
            for (const e of root.querySelectorAll('*')) {
                const inside = e.shadowRoot && copyIn(e.shadowRoot);
                if (inside) return inside;
            }
            return null;
        };
        const copy = copyIn(document);
        if (!copy) return [];
        const dialog = [...copy.querySelectorAll('[aria-modal=true]')].at(-1);
        const isBehind = (e) => dialog && !(dialog.compareDocumentPosition(e) & Node.DOCUMENT_POSITION_FOLLOWING);
        const controls = [...copy.querySelectorAll('[role]')].filter(e => !isBehind(e));
        return controls.map(e => {
            const { left, top, width, height } = e.getBoundingClientRect();
            const name = e.getAttribute('aria-label') || e.textContent;
            return { left, top, width, height, role: e.getAttribute('role'), name };
        });
    }""",
    )
