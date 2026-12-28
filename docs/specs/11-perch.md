# 11 — The Perch

Status: **approved by the owner on 2026-12-23** from an animated mock-up, and built. The rows Style, Tone and Language came with 2.0.1-beta.1, at the owner's suggestion; 2.0.0-beta.1 had the styles in the first list and the languages in the second. The owner expects more revisions before 2.x is stable. Since 2.0.2-beta.1 it remembers picks, also asked for by the owner, who calls it the hot bar; that is its name in the app and the README, and Perch stays the name in the code. It replaces the arc of [05](05-button-and-arc.md) ("The arc", D1) and step 4's arc chips in [10](10-cleanup-styles.md).

## Why

The arc held at most nine chips of two letters, and came from Phone Whisper. Styles, saved prompts and languages need more room and full names, and Budgie should have its own way of picking them.

## What the user sees

Holding the button opens a short list beside the thumb: Style, Tone and Language, each with what it is set to, then As spoken and Settings. Recording starts when the finger lifts, after the pick. A release with no slide still starts the hold recording. The microphone stays off while the thumb slides. A cancelled touch starts nothing. The budgie sits on Style. It hops one row for every slide step (40 dp by default; Button & insertion sets 32, 40 or 56), with a tick. Sliding inwards from Style, Tone or Language opens its choices; sliding back closes them and keeps the pick, which the row then shows. An arrow marks the rows that open a list. In a style, tone or language list, a faint outline marks the choice already in use. Letting go uses everything picked. Sliding past the last row keeps the menu open. A cancelled touch closes the menu, picks nothing and starts nothing. Android sends no later lift after a cancel.

| Row | Letting go there |
|---|---|
| Style, Tone, Language | Uses the picks so far; none means the dictation goes on as the settings say |
| As spoken | No AI cleanup for this dictation; a picked language stays |
| Settings | Opens the main screen. Recording does not start |
| A style: presets, your own styles, saved prompts | Cleans this dictation up in that style, also when cleanup is Never |
| A tone | The style in this tone |
| Original | No translation |
| A language ([Translation.offered]) | Translates into it |
| Add more | Opens the Translation screen. Recording does not start |

- **Quick fix and saved prompts have no tone:** the Tone row is dimmed, says None and doesn't open. A tone picked before comes back with another style.
- **When cleanup is Never** the budgie starts on As spoken, Style says Off and Tone None. Opening Style turns cleanup on for this dictation, also with the style in use; As spoken turns it off again.
- **Letting go without moving changes nothing:** the dictation goes on as the settings say. A cancelled touch closes the menu, picks nothing and starts nothing. A press that ends with no lift starts nothing.
- **A pick is remembered** as the next section says. As spoken never is, and the cleanup mode stays as it is.
- **The label** beside the button ("Polished · Formal · Spanish") says what was picked or is remembered and differs from the settings, until the text is in. It is hidden while the Perch is open. In Retry the ✕ takes its place and the badge on the button shows the language code.
- **Colors** say where a row leads: purple for cleanup, red for as spoken, orange for leaving. The menu itself is in Budgie's navy, yellow and cream on every phone, not in the wallpaper's colors.
- **As spoken with a language** translates with the Quick fix prompt: errors are fixed, nothing is polished. The same goes for a language picked while cleanup is Never.
- **Without a provider** the styles are still listed, and picking one says that cleanup is not set up.

## What is remembered (`HotBar`)

2.0.1-beta.1 forgot every pick after one dictation, which annoyed the owner. The Hot bar screen now has one choice for each of style, tone and language:

| Choice | What a pick does |
|---|---|
| Separately for each app (default) | Stored with the app's package name (`hot_bar_apps`, JSON), and used in that app until another pick there |
| For all apps | A style or tone becomes the setting itself (`CleanupPrompts.selectId`, `selectTone`); a language goes to `hot_bar_language` |
| No, only for one dictation | Nothing is stored. A dictation still starts with that app's saved style, tone and language. A pick lasts for that dictation only |

- **When it applies:** to a dictation that is held or cleaned up. With "Only when I hold the button", a tap stays a plain dictation, untranslated. In Never, a remembered style is where the list opens, but doesn't turn cleanup on; a remembered language does translate a held dictation.
- **Only what changed is stored.** A tone picked in an app leaves its style to the settings. Going back to the settings' own value, or to Original, is a pick like any other.
- **The app** is the one whose field takes input (the input-method hooks, or before Android 13 the focus lookup). Before 13 with the button always shown nothing names it, so the app in front is followed (`followsFrontApp`). An unknown app remembers nothing.
- **What is gone counts as not remembered:** a deleted style or prompt, a language that isn't offered. It is used again when it comes back.
- **A language is stored only once it is known to work,** so a refused pick isn't refused again at every dictation.
- **Changing the choice keeps what the apps remember.** The Hot bar screen lists only the apps that already remember a pick. Those rows use the look of **Button & insertion → Apps**: icons and a **Search all apps** field. Search finds every installed app, including apps with no saved settings. Pick an app to open its style, tone, and language. **Add app** picks an installed launcher app or takes a typed package name. Tap a listed app to set its style, tone and language, or to forget it. A new app starts with the current style, tone and language.
- Privacy: the app's name is stored on the phone and in the Android backup, and never goes to a provider. An app added on the Hot bar screen is stored the same way.

## Following the thumb (`PerchNavigator`)

- **Only movement counts, not where the thumb is.** So the same slide always reaches the same style, and corners work.
- **A row changes** at 0.6 of a step, so a thumb between two rows doesn't flicker. The default step is 40 dp (`perch_step_dp`).
- **At the end of a list** the thumb may slide on; the way back counts from where it turned. The menu stays open. A pick waits for the finger to lift. A cancel while the Perch is open closes it with no pick.
- **The second list opens** after 30 dp inwards. Every change of row starts that count again, because a thumb rarely slides straight up or down: a slant of up to 45° stays in the main list. 24 dp back closes it.
- **Every list opens at the one in use, and every pick stays** when its list closes. Only Add more goes back to the language in use.
- **At the screen's top or bottom** (20 dp) a resting thumb scrolls on: after 250 ms, then a row every 180 ms.
- The up event's place counts, as in the arc.

## Place (`Perch.layout`)

- The main list has five rows of 46 dp, with a small caption over the value. Under its title, another list shows at most 7 rows of 36 dp; the list scrolls and keeps one row beyond the picked one in view.
- The row the budgie starts on opens level with the button, where the safe area allows.
- The lists start 60 dp from the button's centre, clear of the thumb, and stay in the safe area. The other lists share the place beside the main one. If both columns don't fit, the main one gets narrower first, down to 120 dp. A name a little too long is written up to 15 % smaller, so "Professional" fits on a 360 dp screen. Long names are cut.
- On the left edge everything is mirrored except the text.

## Drawing (`PerchView`)

One untouchable window for all lists. It draws only while something moves. With animations off in the system settings everything jumps. TalkBack can't reach the window, so the button announces each row while touch exploration is on.

## TalkBack

The idle button's actions menu offers each language but the one remembered for the app, "Dictate without translation" if there is one, "Dictate without AI cleanup" (Always only), "Dictate in a … tone" for the other tones of the style in use, and "Dictate as …" for every style except the one in use, 16 in all at most. Styles are left out without a provider.

## Tests

`PerchTest`: rows, colors, label, offered styles and their prompts, the navigator (steps, flicker, ends, slants, picks that add up and stay, styles without a tone, Never, resting thumb), scrolling, and the layout on small, large and landscape screens on both edges. `HotBarTest`: what is remembered, for which app, in each mode, and what is gone.

## Phone checklist

- [ ] Slide 40 dp per row by default: comfortable, not jumpy. Button & insertion can set 32, 40 or 56 dp (`perch_step_dp`).
- [ ] Slide past the last row: the menu stays open until you lift your finger.
- [ ] A cancelled touch while the hot bar is open (edge swipe, power button or fold) closes the menu, picks nothing and starts nothing.
- [ ] A style, tone or language list shows a faint outline on the choice already in use.
- [ ] Long vertical slides with either thumb don't open a second list; a deliberate inward slide does.
- [ ] Button near the top and bottom corner, left and right: the last row can be reached.
- [ ] Landscape, and with the keyboard open.
- [ ] The label doesn't cover what one needs to read while dictating.
- [ ] Animations off; font size at its largest.
- [ ] A pick in one app comes back there and nowhere else, also after a restart; before Android 13 too, with the button always shown.
- [ ] A remembered language shows on the label from the start.
- [ ] TalkBack: the actions menu, and the rows read out in a pass-through drag.
