# Settings

This file holds Advanced defaults, backup restore of threads and cluster, and Keep running notes. The settings table stays in [README.md](../README.md). Backup fields stay in [PRIVACY.md](../PRIVACY.md).

## Input path status

The top of main settings shows **Floating button is on** or **Floating button is off**. It also shows **Keyboard voice typing is on** or **Keyboard voice typing is off**. Turn the floating button on in accessibility settings. Turn keyboard voice typing on in Android keyboard settings. Budgie has no in-app switch for keyboard voice typing. When that path is on, settings show the field-read warning.

The main screen has **Shared**, **Accessibility**, and **Voice screen**. The **Keyboard voice typing** row under **Voice screen** opens Android keyboard settings. **Keep the floating button while the keyboard is open** is on by default. It applies when both paths are on.

The setup assistant lets you pick the floating button, keyboard voice typing, or both. It walks through each chosen path. A first run can finish without the accessibility explanation when you use only keyboard voice typing. Next steps use **Turn on the floating button** and **Turn on keyboard voice typing**.

**Button & insertion → Apps** hides only the floating button. It does not turn off keyboard voice typing.

## Advanced

**Advanced** holds:

- CPU threads. A fresh install uses half the cores, at least 1 and at most 4.
- CPU cores. Automatic, or one detected cluster. Little cores save battery. Big cores are fastest. **CPU cores** stays hidden when the app cannot read a core layout. A cluster choice can make transcription slower.
- Idle unload (default 5 min). Sleep time counts. The phone is not woken for this work. Idle time always counts sleep.
- Live transcription (default on)
- Silence trim
- Audio cleanup
- Recording limit (default 10 min). A recording at the limit warns 30 s before, then stops and transcribes.
- Microphone source
- Screen-off unload (default off)
- Lazy load (default on)

## API keys

A saved API key never shows again.

On Android 17, a custom server on your home network needs the local-network permission. Budgie asks when you save that address.

## Hot bar

**AI cleanup → Hot bar** sets whether a picked style, tone or language is remembered for each app, for all apps, or only for one dictation. When a field is only for one dictation, a dictation still starts with that app's saved value. A pick then lasts for that dictation only. The screen lists only the apps that remember a pick. Those rows use the same look as **Button & insertion → Apps**: app icons and a **Search all apps** field. Search finds every installed app, including apps with no saved settings. Pick an app to open its style, tone, and language. **Add app** picks an installed app, or takes a package name. A new app starts with the current style, tone and language. Tap a listed app to change those, or to make it forget. A pick on the hot bar still adds the app you dictate in, unless that field is only for one dictation. **As spoken** always counts for one dictation.

**Button & insertion → Hot bar slide** sets how far you slide to move to the next option: Short (32 dp), Medium (40 dp, the default) or Long (56 dp).

## Backup restore

Android backup saves general settings, including vocabulary, saved cleanup prompts, the cleanup style and its settings, extra instructions, and what the hot bar remembers for which app. A reinstall or a new phone restores those settings automatically.

The backup does not include API keys, downloaded models, or the folder for **Keep in sync**. Enter the API keys again after a reinstall. Download local models again.

The setup assistant and the accessibility notice run again, starting from the restored choices.

The thread count and the CPU cluster come back only when the device model and the core count both match the phone that made the backup. Restore then caps the thread count to this phone's cores. On another phone, that phone keeps its own values.

Full backup facts: [PRIVACY.md](../PRIVACY.md).

## Keep running

If the button stops after you clear recent apps, open **Keep running**. After **clear all** in recent apps, Android restarts the accessibility service only if the maker allows a restart. Otherwise settings show Budgie as not working until you turn the service off and on.

The maker table stays in [README.md](../README.md).

Maker screens change between versions. If one does not open, Budgie tries the next screen it knows, ending at app info. If a screen opens without the setting, search the phone's settings for its name. [dontkillmyapp.com](https://dontkillmyapp.com) has details.
