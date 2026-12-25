# Android TV

Android TV uses the same Compose UI as tablets. There is no separate TV interface, so a change to a shared screen also changes the TV app.

## Detection

`Context.isAndroidTv()` in `TvUtils.kt` treats a device as a TV when it runs in television UI mode or declares the Leanback, television or Fire TV feature. Some TV boxes ship phone builds that declare none of these. They count as a TV when they have USB host and Ethernet but no touchscreen or battery, and are not a car, PC or ChromeOS device.

The result reaches shared UI through `LocalIsTv`. Read that instead of checking the platform or the screen size.

## Focus

The remote only reaches what can take focus, and the user can only follow it when the focus ring is visible.

- Clickables and Material controls draw a ring on their own. An item whose corners are not 12 dp needs `focusOutline(shape)` before `clip` and the click modifier. A clickable that passes its own `ripple()` as well needs `ripple(enableFocusIndication = false)`, or it draws two rings.
- Rows with buttons inside need `tvRowActions()` before the click modifier. Right moves into the buttons and Left moves back to the row.
- Floating buttons need `tvFloatingButton()`, so Up returns to the list under them.
- Masked carousel items need `tvCarouselItem()`, so a focused item scrolls fully into view.
- Do not disable or remove a control in response to its own click. The remote loses its place. `TvNavigationFocus` returns focus to the page when it happens anyway.
- Use `PointerSelectionContainer` instead of `SelectionContainer`, which is an invisible stop for the remote.
- Turn pull-to-refresh off on TV. Focus scrolling pulls the indicator out and nothing releases it.

`TvNavigationFocus` wraps every page. It focuses the page when it opens and restores the opened item on Back. In `MetrolistApp`, Up and Down never enter the navigation rail from a page. Left does.

## Checking a change

Use an Android TV emulator and move through the screen with the D-pad only. Check both directions, Back, holding OK, and the mini player at the bottom. `adb shell input keyevent --longpress` sends the release immediately on Android 9, so it acts as a click there.
