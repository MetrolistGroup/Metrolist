# Accessibility settings

**Settings > Accessibility** adds to what the operating system asks for and never overrides it. Each platform writes the system's choices to `Settings.systemAccessibility`. Read the combined result from `Settings` (`contrastLevel`, `motionScale`, `reducesMotion`, `removesBlur`, `textScale`), not the stored preferences.

| Setting | Android | iOS | Windows | macOS | Linux |
| --- | --- | --- | --- | --- | --- |
| High contrast | Contrast slider, Android 14 or newer | Increase Contrast | High contrast themes | Increase contrast | Portal `contrast`, GNOME `high-contrast` |
| Reduced motion | None | None | None | Reduce motion | Portal and GNOME `reduced-motion` |
| Animations off | Animator duration scale, also set by "Remove animations" | Reduce Motion | Animation effects | None | GNOME `enable-animations`, KDE animation speed |
| Text size | Font size | Dynamic Type | Text size | None | Part of the display scale |
| No blur | "Allow window-level blurs" turned off in developer options | Reduce Transparency | Transparency effects | Reduce transparency | None |

Android and iOS report changes while the app runs. Desktop reads the values when a window opens and when it gets focus. On Linux they come from one `gdbus` call to the XDG desktop portal. System text sizes reach Compose through the density on Android and iOS. The app's minimum text size is the larger of the two, never their product.

## Contrast

Material turns containers light in a dark theme as contrast rises, and dark in a light one. Many rows draw surface text on a container, so `withReadableContainers` keeps containers near the surface. High contrast also replaces artwork behind the player with a plain color, and `Color.dimmed` stops fading secondary text. Text drawn directly on artwork, such as in the full-screen artwork style, keeps its existing scrim.

High contrast and Turn off blur pause the live blur behind the mini player and its settings preview. Both keep the saved background and blur choices so they return when the accessibility settings allow them.

## Motion

`AppMotionDurationScale` is a Compose `MotionDurationScale`. Android puts it in the activity's recomposer and AWT windows inherit it from `desktopApplication`, so it reaches every animation in dialogs and popups too. Compose for iOS creates its own scale, and `IosSystemAccessibilityEffect` writes to that internal class, so check it after a Compose update.

Nucleus gives Tao windows (native Wayland) no way to receive a coroutine context. There, `rememberAppMotionScheme` scales the Material motion scheme itself. Animations with their own `tween` or `spring`, mostly short fades and color changes, keep their speed with **Faster** and **Off**. Remove this case when Nucleus accepts a context.

**Reduced** keeps fades and stops movement. The motion scheme's spatial specs become `snap()`. An animation that moves, resizes or scales content with its own spec must wrap it in `spatialMotion`, or use `resizeMotion`, `slideMotion` or `scaleMotion` for Compose's defaults. Looping decoration checks `rememberReducedMotion()`. Lyrics keep word timing with the Simple style, and use no word animation when the app setting is **Off**.

Crash recovery must not read settings, so its theme provides no motion values and `rememberReducedMotion()` is false there.
