package app.stow.client.store

/** No store test driver on Android host tests (the Android driver needs a Context; the JVM tests cover the store). */
actual fun newStoreHarness(): StoreHarness? = null
