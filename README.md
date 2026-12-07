# Floating Nav

A floating bubble for Android and Android TV, made for mouse use.

- The bubble rests partly hidden on the left or right screen edge. Click it and the icon buttons slide out sideways.
- Drag the bubble anywhere; it snaps to the nearest edge and remembers where you left it.
- Everything is adjustable in the app: **colour theme, bubble size, how much hides off the edge, opacity,
  button size, animation speed**, auto-close and more.
- Pick the buttons you want: Back, Home, Recents, Notifications, Quick settings, Screenshot, Lock screen,
  D-pad, Power menu, Play/pause, Mute, Volume down/up, Android settings and Hide.
- The **Hide** button (or the "Show floating button" switch in the app) turns the bubble off.

## Get the APK

Every push to `main` builds the app automatically.

- Easiest: open the **Releases** page of this repo and download `FloatingNav.apk` from **Floating Nav (latest build)**.
- Or open the **Actions** tab, pick the latest **Build APK** run, and download the `FloatingNav-apk` artifact (a zip containing the APK).

The first build takes a few minutes.

## Install on the TV

Pick one:

- Copy `FloatingNav.apk` to a USB drive and open it with a file manager app on the TV.
- Or use adb: `adb connect <tv-ip>` then `adb install FloatingNav.apk`.

**Updating:** every build is signed with the same key, so a new APK installs straight over the old one
(no uninstall needed) and Android keeps your permissions. (Builds before v1.4 used a different key:
uninstall those once, then install v1.4 or newer.)

## Turn it on

1. Open **Floating Nav** from the TV's app list.
2. Press **Open Accessibility settings**, find **Floating Nav** and switch it on.

If your TV has no usable Accessibility screen, enable it with adb instead:

```
adb shell settings put secure enabled_accessibility_services com.floatingnav/com.floatingnav.NavAccessibilityService
adb shell settings put secure accessibility_enabled 1
```

## "Restricted setting" message (Android 13+)

Apps installed from an APK file (not the Play Store) can't use accessibility until you allow it once:
open **Settings, Apps, Floating Nav**, tap the three dots (top right) and choose **Allow restricted settings**.
Then switch Floating Nav on in Accessibility. This is only needed once per install; updates keep it.

With adb you can do the same in one line: `adb shell appops set com.floatingnav ACCESS_RESTRICTED_SETTINGS allow`

## Notes

- Back, Home and Recents use Android's accessibility actions.
- **D-pad buttons** (left, up, down, right, OK) are optional. Android doesn't let apps send real remote key presses, so they move the focus highlight and click the focused item, the way a remote does in most TV apps. Apps that handle remote keys themselves (some games and video players) may not react. They only look at which item is focused; nothing is stored or sent.
- If the D-pad buttons do nothing after updating, switch Floating Nav off and on again in Accessibility settings.
- Volume uses the system volume control. Some TVs use fixed or HDMI-CEC volume and may ignore it.
- Built for mouse input. Remote (D-pad) navigation of the bubble is not included yet.
