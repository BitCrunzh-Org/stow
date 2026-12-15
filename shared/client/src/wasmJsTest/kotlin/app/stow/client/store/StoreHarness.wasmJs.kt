package app.stow.client.store

/** No store test driver on Wasm (this slice ships no Wasm store, plan 003 "Modules"). */
actual fun newStoreHarness(): StoreHarness? = null
