// Starts the app where the browser can run it; else the plain page in index.html stays (spec 005 AC-3).
(() => {
    'use strict';

    // A Wasm module with an empty struct type (garbage collection) and a function that tail-calls itself.
    // The built app uses both, and no browser older than the ones named on the plain page has both.
    const probe = new Uint8Array([
        0x00, 0x61, 0x73, 0x6d, 0x01, 0x00, 0x00, 0x00, // "\0asm", version 1
        0x01, 0x06, 0x02, 0x5f, 0x00, 0x60, 0x00, 0x00, // types: struct {}, func () -> ()
        0x03, 0x02, 0x01, 0x01, // one function of the second type
        0x0a, 0x06, 0x01, 0x04, 0x00, 0x12, 0x00, 0x0b, // its code: return_call 0
    ]);

    const knowsWasm = () => typeof WebAssembly === 'object' && WebAssembly.validate(probe);

    // Compose draws with WebGL 2.
    const hasWebGl = () => {
        const context = document.createElement('canvas').getContext('webgl2');
        context?.getExtension('WEBGL_lose_context')?.loseContext();
        return context !== null;
    };

    if (!knowsWasm() || !hasWebGl()) return;

    // Set before the body is read, so the plain page never flashes by.
    document.documentElement.classList.add('runs-app');
    document.addEventListener('DOMContentLoaded', () => {
        const app = document.createElement('script');
        app.src = 'helper-web.js';
        document.head.append(app);
    });
})();
