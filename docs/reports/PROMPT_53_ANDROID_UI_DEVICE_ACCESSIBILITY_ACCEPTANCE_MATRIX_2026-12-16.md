# PROMPT 53 — Android UI/device accessibility acceptance matrix

**Assessment date:** 16 December 2026  
**Repository:** `berkah-pos/btp`  
**Source baseline:** `c2f770c4afbd94ef00ad975b19508897ed9fac29`  
**Git tree:** `9b48bb56e7bcd0c87ce945578dc595df8d6c83f7`

## Purpose and limits

This is an acceptance matrix for repeatable checks, not an accessibility certification. Current test infrastructure contains Compose UI instrumentation and the project has AndroidX Compose UI test dependencies. Existing tests exercise specific screens and semantics; they do not establish device-wide coverage across viewport classes, font scales, orientation, or assistive technologies.

The manifest does not lock `MainActivity` to a fixed orientation. That is not proof that every route renders correctly in both orientations. The application `minSdk` is 24 and `targetSdk` is 36; those SDK values are not a statement that all devices or accessibility combinations have been certified.

## Existing automation evidence

| Existing test/source | What it establishes | What it does not establish |
|---|---|---|
| `ProductsScreenHppTest.kt` | Compose test coverage for product form behavior, validation and a focused field (`assertIsFocused`). | Full keyboard traversal, IME behavior on physical devices, TalkBack, or multiple font scales. |
| `DashboardPendingQrisVisibilityTest.kt` | Dashboard Compose UI displays pending QRIS count and total alongside payment-status data. | Accessibility announcements or responsive layout across device profiles. |
| `SettingsBackupDisclosureTest.kt` | Settings screen disclosure, scrolling and controls are tested inside a Compose test container with a 320dp width. | Full application layout at every compact handset size; it is a targeted component-width test. |
| `CashierSavedStateRestorationTest.kt`, `QrisReconciliationNavigationTest.kt`, and other existing Android tests | Targeted cashier/navigation/state behavior in the tested fixtures. | Device certification or the complete matrix below. |

No repository test was found that explicitly varies Android system font scale across the app, systematically rotates the core routes, or drives TalkBack as an automated acceptance test.

## Acceptance matrix

**Status vocabulary:** `Automated-existing` means a relevant automated test currently exists; `Partial` means only part of the scenario is covered; `Manual-required` means no equivalent automated acceptance test was found. A target configuration is not considered passed until the test result is recorded.

| ID | Configuration / scenario | Scope | Existing automation | Required manual acceptance |
|---|---|---|---|---|
| UI-01 | Compact phone viewport; target content width around 320dp | Cashier, products, transaction history, reconciliation, settings | **Partial:** Settings disclosure test uses a 320dp Compose container; product/dashboard/cashier tests cover selected behaviors. | Run the installed app on a compact physical device or emulator. Verify navigation, cards, forms, totals, bottom actions and dialogs remain visible or scrollable. |
| UI-02 | Larger phone viewport; target content width around 400–430dp | Same core routes | **Manual-required** for systematic viewport acceptance. | Repeat UI-01 and check excessive whitespace, alignment, card width and action placement. |
| UI-03 | Default system font scale (1.0) | Cashier, products, transaction history, dashboard, reconciliation, settings | **Partial:** Existing Compose tests use the test environment's default configuration. | Record device model/API level, display size and font scale; verify no clipped labels or hidden numeric totals. |
| UI-04 | Increased font scale (at least 1.3; include 2.0 where the OS/device permits) | Especially cashier checkout, payment statuses, product forms, transaction details and dialogs | **Manual-required.** No explicit font-scale parameterization was found in the current UI tests. | Change Android Settings → Display → Font size; revisit each route. Confirm scroll reachability and that important values/statuses remain distinguishable. |
| UI-05 | Portrait orientation | Cashier, products and transaction history | **Partial:** Existing screen tests run in Compose test containers; they are not an orientation sweep. | Verify navigation, dialogs, keyboard and bottom actions after launch and after route changes. |
| UI-06 | Landscape orientation, only where the activity/device configuration supports it | Cashier, products and transaction history | **Manual-required.** No explicit landscape acceptance test was found. | Rotate the device on each core route. Check that content can scroll, primary actions stay reachable, and dialogs do not extend beyond the usable window. Record routes that intentionally do not support landscape. |
| UI-07 | Software keyboard and touch focus | Product editor and cashier fields/actions | **Partial:** Product form test asserts focus for a validation field. | Show/hide the IME; verify focused field and action are not obscured, focus moves predictably, and the user can complete the form without losing entered values. |
| UI-08 | Hardware keyboard / D-pad traversal where available | High-impact actions: save, checkout, payment choice, confirm/cancel, load more | **Manual-required** for full traversal. | Tab/Shift+Tab and D-pad through controls. Confirm visible focus indication, sensible order, and no focus trap. |
| UI-09 | Screen reader labels and payment status | QRIS choices, PAID/PENDING status, totals, add/remove quantity, save/checkout, reconciliation confirm | **Partial:** Cashier source defines semantics/content descriptions for selected controls; UI tests cover visible payment labels. | With TalkBack enabled, traverse controls and confirm labels, role, checked/selected state and payment status are announced in context. Confirm pending is not announced as paid. |
| UI-10 | Dialog overflow and scroll reachability at increased font scale | Backup password/restore dialogs, confirmation dialogs, reconciliation and checkout feedback | **Manual-required** for large-font/device window combinations. | At increased font scale and compact viewport, check dialog title, explanation, fields, error text, cancel/confirm actions and scroll bounds. |
| UI-11 | Important numeric values | Amount due, paid amount, change, pending QRIS total, transaction total, stock quantity, HPP and profit figures | **Partial:** Existing tests assert selected dashboard/payment values. | At compact width and large font, verify digits are not truncated, grouped incorrectly, clipped or separated from their labels/status. |

## Reproducible commands

Run from the Android repository root.

### Current CI-equivalent quality/compile checks

```bash
./gradlew testDebugUnitTest compileDebugAndroidTestKotlin lintDebug assembleDebug
```

The current Android CI workflow also runs `assembleQa` and `:app:bundleRelease` as part of its configured quality task list. The workflow compiles Android instrumentation-test Kotlin but does not by itself prove that every connected-device UI test has executed on a physical device.

### Execute connected instrumentation tests

With a compatible emulator or physical device connected and visible to `adb devices`:

```bash
adb devices
./gradlew connectedDebugAndroidTest
```

Use the test runner and existing test classes. Do not report connected instrumentation as passed unless the command actually ran and its result is retained.

## Manual run record

For each manual run, record: date/time; tester role; device manufacturer/model; Android API level; display resolution/density; effective dp width; font scale; orientation; TalkBack state; route/test IDs; pass/fail; reproduction steps; screenshot/video reference if collected without customer data.

A failed configuration must remain visible as a failure or known gap. Do not mark a scenario passed because the source compiles.

## Known gaps

1. No systematic compact-versus-large device sweep.
2. No explicit app-wide font-scale parameterization.
3. No systematic portrait/landscape matrix for core screens.
4. No automated TalkBack acceptance evidence.
5. No complete hardware keyboard/D-pad traversal test.
6. No device matrix confirming dialogs and critical numbers at larger font scales.

## Acceptance conclusion

**Partial — matrix documented; existing automation identified; manual-device acceptance remains open.** The current infrastructure supports Compose UI instrumentation and compilation. It does not support a truthful claim of comprehensive device/accessibility coverage or full accessibility certification.
