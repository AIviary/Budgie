# 11 — The Perch

Status: **approved by the owner on 2026-12-23** from an animated mock-up, and built. Tones and the Language row were added for 2.0.0-beta.2, from a sketch the owner approved the same day. It replaces the arc of [05](05-button-and-arc.md) ("The arc", D1) and step 4's arc chips in [10](10-cleanup-styles.md).

## Why

The arc held at most nine chips of two letters, and came from Phone Whisper. Styles, saved prompts and languages need more room and full names, and Budgie should have its own way of picking them.

## What the user sees

Holding the button starts a recording, as before, and opens a list of cleanup styles beside the thumb. The budgie sits on the style in use. It hops one row for every 24 dp the thumb slides, with a tick. Sliding inwards from a style opens its tones, and from the Language row the languages; sliding back closes them. Each list has its title (STYLE, TONE, LANGUAGE), and an arrow marks the rows that open one. Letting go picks what is lit.

| Row | Letting go there |
|---|---|
| Presets, Custom (if there is one), saved prompts | Cleans this dictation up in that style, also when cleanup is Never |
| As spoken | No AI cleanup for this dictation |
| Language | Nothing by itself; it shows the language once one is picked |
| Settings | Drops the recording and opens the main screen |
| A tone, beside a preset (not Quick fix) or Custom | That style in this tone |
| Original | No translation |
| A language ([Translation.offered]) | Translates into it |
| Add more | Drops the recording and opens the Translation screen |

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
- **The second list opens** after 30 dp inwards. Every change of row starts that count again, because a thumb rarely slides straight up or down: a slant of up to 45° stays in the styles. 24 dp back closes it.
- **The tones open at the tone in use** and go back to it when they close. **A language stays picked** when its list closes, so a style and a tone can follow; only Add more goes back to Original.
- **At the screen's top or bottom** (20 dp) a resting thumb scrolls on: after 250 ms, then a row every 180 ms.
- The up event's place counts, as in the arc.

## Place (`Perch.layout`)

- Under the title, at most 7 rows of 36 dp show; the list scrolls and keeps one row beyond the picked one in view.
- The style in use opens level with the button, where the safe area allows.
- The lists start 60 dp from the button's centre, clear of the thumb, and stay in the safe area. Tones and languages share the place beside the styles. If both columns don't fit, the styles get narrower first, down to 108 dp, so "Professional" fits on a 360 dp screen. Long names are cut.
- On the left edge everything is mirrored except the text.

## Drawing (`PerchView`)

One untouchable window for all lists. It draws only while something moves. With animations off in the system settings everything jumps. TalkBack can't reach the window, so the button announces each row while touch exploration is on.

## TalkBack

The idle button's actions menu offers each language, "Dictate without AI cleanup" (Always only), "Dictate in a … tone" for the other tones of the style in use, and "Dictate as …" for every style except the one in use, 16 in all at most. Styles are left out without a provider.

## Tests

`PerchTest`: rows, colors, label, offered styles and their prompts, the navigator (steps, flicker, ends, slants, all three lists, a language kept while a style and tone follow, resting thumb), scrolling, and the layout on small, large and landscape screens on both edges.

## Phone checklist

- [ ] Slide 24 dp per row: comfortable, not jumpy. The number is `Perch.STEP_DP`.
- [ ] Long vertical slides with either thumb don't open the tones; a deliberate inward slide does.
- [ ] Button near the top and bottom corner, left and right: the last row can be reached.
- [ ] Landscape, and with the keyboard open.
- [ ] The label doesn't cover what one needs to read while dictating.
- [ ] Animations off; font size at its largest.
- [ ] TalkBack: the actions menu, and the rows read out in a pass-through drag.
