# Settings

This file holds the Battery and speed presets and defaults, App by app and hot bar rules, backup restore of threads and cluster, and Keep running notes. The settings table stays in [README.md](../README.md). Backup fields stay in [PRIVACY.md](../PRIVACY.md).

## Main screen

Two lines at the top say whether the floating button and keyboard voice typing are on or off. The status card comes next, then **Next steps** while something is missing. Every row below shows what is in use now.

Turn the floating button on under **Button and hot bar**, which opens the accessibility settings. **Keyboard voice typing** opens Android keyboard settings. Budgie has no in-app switch for that path. Its page always says: Keyboard voice typing does not work with Gboard. The Floating button still works with Gboard. When that path is on, its page shows the field-read warning. **Keep the floating button while the keyboard is open** is on by default. It applies when both paths are on.

The setup assistant lets you pick the floating button, keyboard voice typing, or both. It walks through each chosen path. A first run can finish without the accessibility explanation when you use only keyboard voice typing. The last question is AI cleanup. That page says that the result can be incomplete, incorrect, or unexpected. **Not now** sets cleanup to Never. **Yes, set it up** adds a page each for the service and its key, when to clean up, the style, and the tone. The page for when to clean up is left out with keyboard voice typing only, which cleans up in both cases. The tone page is left out for Quick fix, which has no tone. Next steps use **Turn on the floating button** and **Turn on keyboard voice typing**.

## Battery and speed

These settings are for speech to text on this phone. The cloud doesn't use them. A preset sets all of them at once:

| Setting | Save battery | Balanced (default) | Always ready |
|---|---|---|---|
| CPU threads | 2 | half the cores, at least 1 and at most 4 | 4 |
| CPU cores | little cores | automatic | automatic |
| Free model memory when idle | after 2 min | after 5 min | never |
| Free the model when the screen turns off | on | off | off |
| Load the model at the first dictation | on | on | off |
| Transcribe while you speak | on | on | on |

The thread count never goes above the number of cores. Change any setting by hand and the choice reads **My mix**. Budgie asks before a preset replaces your own mix.

- The values of the presets are not measured on phones yet.
- With **Load the model at the first dictation** off (**Always ready**), Budgie loads the model when it starts. The exception: a model whose loading ended Budgie last time is not loaded at the start, only at the next dictation. Another model loads at the start as usual.
- **CPU cores** stays hidden when the app cannot read a core layout. Little cores save battery. Big cores are fastest. A choice other than automatic can make transcription slower.
- Idle time counts sleep. The phone is not woken for this work.
- After the floating button and keyboard voice typing both leave, Budgie keeps a loaded model for this idle time. The next dictation reuses it. **Never** keeps the loaded model until screen-off release, memory pressure, or the end of the process.

## Recording

- Microphone access, and the microphone mode
- Recording limit (default 10 min). A recording at the limit warns 30 s before, then stops and transcribes. A recording also stops before the phone's memory for it runs out, with **Off** and before a set limit. This stop comes after about 17 minutes on most phones, and earlier on a phone with little memory.
- **Keep the screen on while dictating** and **Cancel when the screen turns off**
- **Skip silence** and **Even out the sound** (both on by default)

## AI services

A saved API key never shows again.

A public custom server needs an `https://` address. A server on this phone may use `http://`. A local-network server may use `http://`; Budgie then warns that others on the network can see the text and the API key. Budgie checks the address that the connection uses. A name that looks local and resolves to a public IP needs https.

On Android 17, a custom server on your home network needs the local-network permission. Budgie asks when you save that address, including a name such as `pc` or `nas.local`.

## Hot bar

**Button and hot bar** sets whether a picked style, tone or language is remembered for each app, for all apps, or only for one dictation. When a field is only for one dictation, a dictation still starts with that app's saved value. A pick then lasts for that dictation only. **As spoken** always counts for one dictation. A pick on the hot bar during a recording always lasts for that dictation only. Budgie does not save it.

**Hold time** sets how long you hold the button before the hot bar opens: Short (0.6 s), Normal (0.8 s, the default) or Long (1.2 s). The ring around the button fills in this time. A long hold gives you more time to see the ring and its color. The same time applies to a hold that discards or stops waiting.

**Slide distance** sets how far you slide to move to the next option: Short (32 dp), Medium (40 dp, the default) or Long (56 dp).

**Text size** sets the size of the hot bar text: Default (100%), Large (115%), Larger (130%) or Largest (150%). The steps are the same as the Android font size steps.

- The rows get taller with the text. Fewer rows show at a time. Slide on, or rest your thumb at the top or bottom of the screen, to see the others.
- The label beside the button uses the same size.
- Android's font size applies on top of this setting, up to 125%. Android's **Bold text** setting also applies.
- The hot bar keeps its own colors at every size. The list titles and the budgie keep their size.

## Look of the button

**Button size** sets the size of the button: Normal (44 dp, the default), Large (56 dp) or Extra large (72 dp). The hold ring, the glyph and the language badge grow with the button.

**Button and hot bar** sets a color and an opacity for three states: **While waiting**, **While recording** and **While recording with AI cleanup**. Pick the hue and strength on the chart, then the brightness and the opacity. The opacity goes from 20% to 100%, so the button never vanishes. The budgie on it turns black on a light color.

- The ring around the button and the glowing screen edge use your colors, always solid. The hot bar keeps its own colors.
- While Budgie transcribes or offers a retry, the button is solid and keeps its own colors.
- **Use default** goes back to the default: the theme's color while waiting, red for a recording, purple with AI cleanup.
- A recording with AI cleanup also shows a sparkle on the button for the full recording. You do not need to tell red from purple.
- On orange (retry), the retry icon is black. On red and purple, the budgie is white.
- **Outline** (off by default) puts a thin black or white ring around the button. The ring contrasts with the button color, so the button shows on any background. The opacity applies to the outline too.
- **Show the state in words** (off by default) adds a label beside the button: Recording, Recording with cleanup, Working or Tap to retry. Your hot bar picks follow the state on the same label. The label can use two lines.
- **Animations** off: the budgie holds still on the button, on the hot bar and on the keyboard voice screen, and the hot bar opens without unfolding. The ring that shows how long to hold still fills.

## Feedback

**Glowing screen edge** is Off (the default), Thin (14 dp) or Wide (32 dp). While you record, the screen edges glow in the button color. A wide glow is easier to see from the side of your eye. A glow that was on before this setting came stays Thin.

Messages above the button stay for 1 to 4 seconds. If you set a longer **Time to take action** in Android's accessibility settings, the messages stay for that time.

## App by app

At the top, choose whether the floating button hides in the apps you pick, or shows only in them. This does not turn off keyboard voice typing.

The list holds every app with settings of its own: a place on that list, or a style, tone or language. Tap an app to change them. **Same as everywhere** follows your settings. **Search all apps** finds every installed app. **Add app** picks an installed app, or takes a package name. Nothing is stored for an app until you change something. A pick on the hot bar adds the app you dictate in, unless that field is only for one dictation.

**Forget** removes an app's style, tone and language, and takes it off the floating button's list.

What you set to be remembered for all apps is the same in every app, whatever an app has here.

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
