# Simple TV (SimpleIPTV v2)

A very simple live TV app for Android TV and Android phones, made for easy use by an elderly person.
Opens straight into fullscreen TV. No accounts, no settings, nothing to configure.

Ships with tested, working public channels from Bangladesh and India only
(see `channels.m3u` — Bangladesh general + news, sports, Bangla/Hindi film, Islamic).

## Controls

**TV remote**
- **Up / Down** (or Channel +/-) — previous / next channel
- **Number keys** — type the channel number to jump straight to it
- **OK** or **Back** — open the big channel list
- **Left / Right** (in the list) — change group: Favourites, Bangladesh, News, Sports, India Bangla, Hindi Film, Islamic
- **OK** (in the list) — play that channel
- **Hold OK** (in the list) — add/remove a channel from Favourites ★
- **Back** (in the list) — back to fullscreen TV

**Phone (touch)**
- Swipe up / down — change channel
- Tap — open/close the channel list

## How it looks after itself

- Starts playing automatically: the last-watched channel, or Zee Bangla the first time.
- Every channel has backup links. If a link fails, the app tries the next backup by itself.
- If a channel is fully dead, it shows "This channel is not working. Moving to the next one…" and moves on by itself.
- If the internet drops, it shows "No internet, trying again…" and reconnects by itself.
- If a stream freezes, it reloads by itself.
- No error codes, no popups to dismiss, no screen you can get stuck on.

## Updating channels without a new APK

On every start, the app downloads the latest channel list from:

`https://raw.githubusercontent.com/AhsanRahman123/SimpleIPTV/main/channels.m3u`

If that succeeds it uses (and saves) the new list; if not, it uses the last saved
copy, or the list built into the APK. **To fix a dead channel later, just edit
`channels.m3u` in this repo — no new APK, no visit to the TV.**

In the m3u file, repeated entries with the same channel name are that channel's
backup links. `group-title` is the on-screen group, `tvg-country` is BD or IN.

## Handover notes (install once, then leave it)

Check once at install time:
1. The TV is connected to the internet.
2. The app opens straight into a playing channel (Zee Bangla on first run).
3. Up/Down changes channels, OK opens the list, Back returns to fullscreen.

After that, all fixes happen by editing `channels.m3u` in this repo.

## Building

Standard Android project (Kotlin, Media3 ExoPlayer, minSdk 21):
open in Android Studio or run `gradle assembleDebug`, or use the GitHub Actions
workflow ("Build APK"). The v2 APK delivered on 2026-11-27 was assembled with
the Android SDK command-line tools (aapt2 + kotlinc + d8 + apksigner) because
the Gradle daemon could not run in the build sandbox; the project itself is a
normal Gradle project.
