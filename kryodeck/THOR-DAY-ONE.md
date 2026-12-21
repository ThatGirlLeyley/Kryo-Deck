# Thor day-one checklist (Garden)

Use this list on the first day with the Thor. Tick each line and write a short note.
No code changes are needed for this list.

## 1. Install
- [ ] Install `kryodeck-Garden.apk` (not `kryodeck.apk`).
- [ ] Settings shows "Garden build 2". The Garden number stays at 2 until the first Garden change.
- [ ] Settings update check reads `garden=` from the release notes and says "up to date".
- [ ] Note any Android warning when you install from a file manager or browser.

## 2. First-run setup
- [ ] Note the Android version and the size of both screens.
- [ ] The Games tab finds the `Games` folder.
- [ ] Run **Test SNOW**. It should show OK. The X11 trace should show the server start and a client connect.
- [ ] Note the default settings: driver, Direct3D, Box64 preset, screen size.
- [ ] Try one game with the phone driver first, then with Turnip.

## 3. Dual-screen layout
- [ ] Note how Android shows the two screens to apps: one large display, or two displays.
- [ ] Note where Kryodeck opens: top screen, bottom screen, or both.
- [ ] Open Play and a game window. Is the picture cut, stretched, or on the wrong screen?
- [ ] Write what you want on each screen (for example: game on top, controls and Play log on bottom).

## 4. Controller input
- [ ] Note which controls the Thor has: sticks, D-pad, face buttons, triggers, back, start.
- [ ] Check that Android sees the controls as a gamepad (a gamepad test app can show this).
- [ ] In Kryodeck, try the stick or D-pad: does the focus move, and can you pick items?
- [ ] Try the controls in a game window later. Touch and key input for the X11 display comes after the window works.

## 5. What to record for testing
- [ ] Device name, Android version, Garden build number.
- [ ] A short note and a screenshot for each check above: pass, fail, or what looked wrong.
- [ ] For any failure: the Play log **Copy** text (it includes the crash part), and `kryoto/crash.txt` if it exists.
- [ ] The settings used for each game try: driver, Direct3D, Box64 preset, screen size.
- [ ] Battery or heat notes only if the Thor gets hot or slow.

Send the notes and logs in one message. They will be sorted into Garden fixes.
