# Floating Nav

A floating bubble for Android and Android TV, made for mouse use.

- The bubble rests partly hidden on the left or right screen edge. Click it and the icon buttons slide out sideways.
- Drag the bubble anywhere; it snaps to the nearest edge and remembers where you left it.
- Everything is adjustable in the app: **colour theme, bubble size, how much hides off the edge, opacity,
  button size, animation speed**, auto-close and more.
- Pick the buttons you want: Back, Home, Recents, Notifications, Quick settings, Screenshot, Lock screen,
  Power menu, Play/pause, Mute, Volume down/up, Android settings and Hide.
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

**Updating:** every build is signed with a different debug key, so **uninstall the old version first**
(or `adb install -r` will fail with a signature error).

## Turn it on

1. Open **Floating Nav** from the TV's app list.
2. Press **Open Accessibility settings**, find **Floating Nav** and switch it on.

If your TV has no usable Accessibility screen, enable it with adb instead:

```
adb shell settings put secure enabled_accessibility_services com.floatingnav/com.floatingnav.NavAccessibilityService
adb shell settings put secure accessibility_enabled 1
```

## Notes

- Back, Home and Recents use Android's accessibility actions. The service does not read your screen.
- Volume uses the system volume control. Some TVs use fixed or HDMI-CEC volume and may ignore it.
- Built for mouse input. Remote (D-pad) navigation of the bubble is not included yet.
