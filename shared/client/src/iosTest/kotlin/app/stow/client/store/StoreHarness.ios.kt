package app.stow.client.store

/** No store test driver on iOS (the native driver is checked on macOS, plan 003 "Test strategy"). */
actual fun newStoreHarness(): StoreHarness? = null
