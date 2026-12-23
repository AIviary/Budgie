# 11 — The Perch

Status: **approved by the owner on 2026-12-23** from an animated mock-up, and built. The rows Style, Tone and Language came with 2.0.1-beta.1, at the owner's suggestion; 2.0.0-beta.1 had the styles in the first list and the languages in the second. The owner expects more revisions before 2.x is stable. It replaces the arc of [05](05-button-and-arc.md) ("The arc", D1) and step 4's arc chips in [10](10-cleanup-styles.md).

## Why

The arc held at most nine chips of two letters, and came from Phone Whisper. Styles, saved prompts and languages need more room and full names, and Budgie should have its own way of picking them.

## What the user sees

Holding the button starts a recording, as before, and opens a short list beside the thumb: Style, Tone and Language, each with what it is set to, then As spoken and Settings. The budgie sits on Style. It hops one row for every 24 dp the thumb slides, with a tick. Sliding inwards from Style, Tone or Language opens its choices; sliding back closes them and keeps the pick, which the row then shows. An arrow marks the rows that open a list. Letting go uses everything picked.

| Row | Letting go there |
|---|---|
| Style, Tone, Language | Uses the picks so far; none means the dictation goes on as the settings say |
| As spoken | No AI cleanup for this dictation; a picked language stays |
| Settings | Drops the recording and opens the main screen |
| A style: presets, Custom (if there is one), saved prompts | Cleans this dictation up in that style, also when cleanup is Never |
| A tone | The style in this tone |
| Original | No translation |
| A language ([Translation.offered]) | Translates into it |
| Add more | Drops the recording and opens the Translation screen |

- **Quick fix and saved prompts have no tone:** the Tone row is dimmed, says None and doesn't open. A tone picked before comes back with another style.
- **When cleanup is Never** the budgie starts on As spoken, Style says Off and Tone None. Opening Style turns cleanup on for this dictation, also with the style in use; As spoken turns it off again.
- **Letting go without moving changes nothing:** the dictation goes on as the settings say. So does a cancelled touch.
- **A pick is for one dictation** and its retry. The saved mode, style and tone stay.
- **The label** beside the button ("Polished · Formal · Spanish") says what was picked, until the text is in. In Retry the ✕ takes its place and the badge on the button shows the language code.
- **Colors** say where a row leads: purple for cleanup, red for as spoken, orange for leaving. The menu itself is in Budgie's navy, yellow and cream on every phone, not in the wallpaper's colors.
- **As spoken with a language** translates with the Quick fix prompt: errors are fixed, nothing is polished. The same goes for a language picked while cleanup is Never.
- **Without a provider** the styles are still listed, and picking one says that cleanup is not set up.

## Following the thumb (`PerchNavigator`)

- **Only movement counts, not where the thumb is.** So the same slide always reaches the same style, and corners work.
- **A row changes** at 0.6 of a step, so a thumb between two rows doesn't flicker.
- **At the end of a list** the thumb may slide on; the way back counts from where it turned.
- **The second list opens** after 30 dp inwards. Every change of row starts that count again, because a thumb rarely slides straight up or down: a slant of up to 45° stays in the main list. 24 dp back closes it.
- **Styles and tones open at the ones in use, and every pick stays** when its list closes. Only Add more goes back to Original.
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

The idle button's actions menu offers each language, "Dictate without AI cleanup" (Always only), "Dictate in a … tone" for the other tones of the style in use, and "Dictate as …" for every style except the one in use, 16 in all at most. Styles are left out without a provider.

## Tests

`PerchTest`: rows, colors, label, offered styles and their prompts, the navigator (steps, flicker, ends, slants, picks that add up and stay, styles without a tone, Never, resting thumb), scrolling, and the layout on small, large and landscape screens on both edges.

## Phone checklist

- [ ] Slide 24 dp per row: comfortable, not jumpy. The number is `Perch.STEP_DP`.
- [ ] Long vertical slides with either thumb don't open a second list; a deliberate inward slide does.
- [ ] Button near the top and bottom corner, left and right: the last row can be reached.
- [ ] Landscape, and with the keyboard open.
- [ ] The label doesn't cover what one needs to read while dictating.
- [ ] Animations off; font size at its largest.
- [ ] TalkBack: the actions menu, and the rows read out in a pass-through drag.
