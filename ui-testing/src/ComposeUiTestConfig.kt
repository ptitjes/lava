package io.github.ptitjes.lava.ui.testing

import de.infix.testBalloon.framework.core.TestConfig

/**
 * Configures a TestBalloon suite that depends on Compose UI (`runComposeUiTest`) or Compose Runtime
 * (`presenter.test` / Molecule).
 *
 * On Android host-JVM unit tests, Compose UI and Compose Runtime require Android framework APIs
 * (`android.os.Looper`, `android.os.Trace`, `android.util.Log`) that are unmocked on
 * `mockable-android.jar`, so this unconditionally disables execution on `@android` (reporting tests
 * as ignored while keeping them compiled). On JVM, iOS, and WasmJS, suites execute normally via
 * Skiko.
 */
expect fun TestConfig.composeUiTest(): TestConfig
