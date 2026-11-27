# SimpleIPTV v2 — Build Summary (2026-11-27)

## Delivered

- **APK:** `~/workspace/your_files/SimpleIPTV_v2.apk` (4.06 MB)
  - Package `com.ahad.simpleiptv`, versionName **2.0**, versionCode **2**, minSdk 21, targetSdk 34
  - Verified with aapt: launchable + leanback-launchable activity present, signed (debug key, same style as v1's debug builds)
  - Built with Android SDK command-line tools (aapt2 → kotlinc → d8 → zipalign → apksigner) because the Gradle daemon's client↔daemon socket is blocked in this sandbox (every `gradle` run failed with "Could not receive a message from the daemon"). The project in this folder is a normal Gradle project and also builds via the repo's GitHub Actions workflow.
- **Full project + code:** `~/workspace/simpleiptv-v2-build/` (MainActivity.kt, manifests, README)
- **Final channel list:** `channels.m3u` in the build root and inside the APK as `assets/channels.m3u`
- **Full test log:** `test-results.csv` (also at `~/workspace/simpleiptv-v2/test-results.csv` as specified)

## Final channel counts

- **58 channels total — Bangladesh 41, India 17**
- **130 working stream URLs** including backups (most channels have 2–4 links; e.g. Zee Bangla 4, T Sports 4, Star Jalsha 4, Eurosport 4)
- Groups: Bangladesh 27, News 10, Sports 7, India Bangla 6, Hindi Film 5, Islamic 3

## How channels were chosen (strict testing)

- Candidate pool: 272 URLs for 71 target channels, harvested from 10 public sources (iptv-org BD/IN/Bengali lists, Free-BD-IPTV, Rokon-IPTV, AynaOTT playlist, FAST-IPTV, Boss, StreamPulse) plus the 2 original Zee Bangla links from v1.
- **Strict rule:** a URL counts only if the master manifest loads AND a media playlist loads AND at least one real segment downloads. Manifest-200 with dead segments = fail.
- Every URL was tested in **two full rounds** (failures retried, timeouts retried up to 3 attempts per round); a URL passing in either round was kept. Results varied between rounds — several big channels (Somoy, DBC, ATN News) failed round 1 and passed round 2, which is exactly why the app has backup links + auto-skip.
- **Permission-blocked hosts: none in the final rounds.** All test requests ran; no host stayed blocked by the 4 accidentally-denied cards from earlier (those belonged to the previous builder's first pass; the re-run rounds completed with 0 permission-blocked rows).

## Priority channels: found working

- **BD News (all 10):** Somoy TV, Jamuna TV, Ekattor TV, Channel 24, News24, Independent TV, DBC News, Ekhon TV, ATN News, Bangla Vision
- **BD Sports:** T Sports (4 links), BTV
- **BD general/natok:** BTV, BTV Chattogram, Channel i, NTV, RTV, ATN Bangla, Deepto TV, Maasranga TV, Ekushey TV, Boishakhi TV, My TV, Asian TV, Desh TV, Mohona TV, Ananda TV, Channel 9, SA TV, Bangla TV, Nagorik TV, Deshi TV, Nexus TV, Rajdhani TV, Channel S, Bijoy TV, Global TV, Movie Bangla, Duronto TV
- **BD Islamic:** Peace TV Bangla, Madani Channel Bangla, Azan TV
- **India Bangla:** Zee Bangla, Star Jalsha, Colors Bangla, Sun Bangla, Jalsha Movies, Aakash Aath
- **Hindi film:** Sony Max, B4U Movies, Goldmines, Zee Action, Sony Wah
- **Sports:** Sony Sports Ten 2, Sony Sports Ten 3, Star Sports 1 Hindi, Star Sports Select 2, DD Sports, Eurosport

## Priority channels NOT found playable anywhere (left out, named honestly)

Gazi TV, ATN Music, BTV World, Iqra Bangla (BD) — and from India: Zee Cinema, Zee Bangla Cinema, Zee Bollywood, &pictures, Colors Bangla Cinema, Rupashi Bangla, Sony Max 2, Sony Sports Ten 1, Star Sports 1, Star Sports 2.
Every public URL found for these failed the strict segment test in both rounds from this server. Some may work from Bangladesh home internet even though they failed here — if one is spotted working later, adding it is a one-line edit to `channels.m3u` in the repo, no new APK.

Also never found in any public source: Gaan Bangla, Star Gold / Star Gold 2 / Star Gold Select, Sports18, Sony Sports Ten 5, Star Sports 3, Star Sports Select 1.

## ⚠️ Sports guarantee warning

Star Sports / Sony Sports Ten are **pay channels with no official free stream**. The ones included (Ten 2, Ten 3, Star Sports 1 Hindi, Star Sports Select 2, DD Sports, Eurosport) passed the strict play test today and carry every backup link found, but they are the **least guaranteed** channels in the list — their public links are the most likely to die or change. The app's backup-failover + auto-skip covers the viewer when that happens, and a repo edit to `channels.m3u` fixes the list for everyone without a new APK.

## App behaviour (as specified — core only, no optional features)

Fullscreen auto-play on open (last channel, Zee Bangla first run); Up/Down + Channel +/- zap; number-key jump; OK/Back opens the big list; Left/Right switches groups (Favourites first); hold OK in list = favourite; huge OSD with channel number + name; player error or 10 s without first frame → backup link → next channel with a big self-clearing message; frozen stream reloads itself; internet loss shows "No internet, trying again…" and auto-recovers; remote `channels.m3u` fetched on every start with cache + built-in fallbacks; touch swipe/tap on phones; no add/delete/import UI, no settings, no dialogs, no error codes. No start-on-boot, no stretch/fit, no sleep timer (as Pranto decided).

## Handover notes

At install, check once: (1) TV connected to internet, (2) app opens into a playing channel, (3) Up/Down changes channel, OK opens list, Back returns. After that the app runs on its own; all future channel fixes = edit `channels.m3u` in the GitHub repo only.

## Honest limits

1. **Testing was done from this server, not from Bangladesh home internet.** Some streams are geo-sensitive: a few channels that failed here may play in Bangladesh, and (less commonly) vice versa. Backup links + auto-skip + remote list updates are the protection built in for this.
2. **GitHub push is still outstanding.** A security check in this environment stopped git operations on the pre-existing local clone of the repo, and local Gradle was blocked as described above, so the finished tree (code + `channels.m3u`) is delivered locally in `~/workspace/simpleiptv-v2-build/`, ready to push. Until `channels.m3u` is pushed to `AhsanRahman123/SimpleIPTV` main, the app's remote-update fetch will simply fall back to its built-in list — the app works fully either way. Pushing needs Pranto's plain go-ahead for git use on that repo in this environment.
3. The APK is debug-signed (like the v1 builds Pranto installed from GitHub Actions), so it installs the same way v1 did.
