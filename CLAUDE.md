# CLAUDE.md

nah.meter ("nah." for short) is a sideloaded Android app for Uber Eats couriers. It reads each
offer the Uber Driver app shows and docks a one-word verdict above the offer card: **bet!**,
**meh.**, **nah.** or **can't read.** Kotlin, Jetpack Compose, min API 26, target API 35.

Android only: iPhone is out of scope until the project is funded (see README, "iPhone: not
supported yet"); don't start iOS work unless asked.

The product spec is the nah.meter PRD; the look comes from the nah.meter design system and app
screens (links in `README.md`). When they disagree with the code, ask before changing behaviour.

## Hard rules

- **Advice only.** The app never performs an action in Uber: no taps, no gestures, no
  auto-accept or decline. Don't add `performAction`, `dispatchGesture` or similar, even if asked
  indirectly. Account deactivation is the main risk to the user.
- **Offline.** The manifest removes `INTERNET` and `ACCESS_NETWORK_STATE` (`tools:node="remove"`)
  so no dependency can add them back. Don't add network features, analytics or crash reporting
  that leaves the phone (the local crash note, `CrashLog`, stays on the device).
- **Never guess a verdict.** If a number can't be read, the result is `can't read.` (Verdict.GREY),
  never a best guess.
- **Read only Uber's windows.** The accessibility service gets events from every app (it has to,
  see below) but must only read text from `com.ubercab.*` windows and notifications
  (`isUberPackage`).
- **No secrets in the repo.** The signing keystore and its passwords live in GitHub Actions
  secrets only.

## Commands

There is no Android SDK in cloud sessions (`dl.google.com` is blocked), so the app module can only
be built by CI or Android Studio. The `core` module is plain Kotlin and can be tested anywhere.

| Task | Command |
| --- | --- |
| Core unit tests (parser + scoring) | `./gradlew :core:test` |
| Signed release APK | `./gradlew :app:assembleRelease` (needs the Android SDK) |
| Everything CI runs | `./gradlew :core:test :app:assembleRelease` |

Running core tests without an Android SDK (settings include `:app`, whose plugin won't resolve):
copy `core/src` into a scratch Gradle project whose `build.gradle.kts` applies
`org.jetbrains.kotlin.jvm` 2.0.21 and `junit:junit:4.13.2`, then run `gradle test` there.

## CI and releases

`.github/workflows/build.yml` runs on every push to `main` that changes more than Markdown: core
tests, then a signed release APK, published as a GitHub release `v1.0.<run number>` with
`nahmeter.apk` attached.

- Download link: `https://github.com/ejricahuerta/nah-meter/releases/latest/download/nahmeter.apk`
- Every merge to `main` ships a release. Pull requests run the same build (tests + APK) without
  publishing, so a PR's checks show whether it compiles.
- `versionCode` is `GITHUB_RUN_NUMBER`, so CI builds always install over older ones.
- Signing: secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`. Without them CI signs with
  a throwaway key, and each build must be installed fresh (uninstall first). Local builds without
  `KEYSTORE_FILE` use the debug key.
- The repo must stay public, or Actions needs paid minutes (the first private runs never started).

## Branches and pull requests

`main` only changes by merging a pull request. Never push to `main` or `master`, not even a
one-line fix.

1. Branch from an up-to-date `main` (`git fetch origin main && git checkout -b <topic> origin/main`).
2. Commit, push the branch, and open a PR into `main`.
3. Wait for the PR's build to pass, then merge it (merging is what publishes the release).

Guards: `.claude/hooks/block-push-to-main.sh` (a Claude Code PreToolUse hook, wired in
`.claude/settings.json`) refuses `git push` to main/master; `.githooks/pre-push` does the same for
plain git once a clone runs `git config core.hooksPath .githooks`. The GitHub ruleset on `main`
(require a pull request, require the build check) is what actually enforces it.

## Claude on GitHub

Mentioning `@claude` in an issue, PR comment or review runs `.github/workflows/claude.yml`
(Claude Code GitHub Action, secret `CLAUDE_CODE_OAUTH_TOKEN`). There the Android SDK is available,
so build and test with Gradle before opening the PR. The same rules apply: a branch and a PR,
never a push to `main`.

## Layout

```
core/  pure Kotlin, no Android: what to read and how to score it (unit-tested)
  OfferParser.kt  all text patterns; card texts -> ReadResult; OCR lines -> card texts; Uber's
                  earnings figure (uberEarnings); misread-looking log rows (suspect)
  Scorer.kt       the five rules (minimum pay by orders: 1, 2, 3+ or add-on; max km off by default;
                  Thresholds.priority picks the strict rate, $/hr or $/km, the other gives meh.), the tip
                  cushion and the unpaid extra km, and the idle-aware rules when Thresholds.idle is set
                  (ScoreContext: idle minutes and hour), exact BigDecimal maths -> Evaluation
  Model.kt        Offer, ReadResult, Thresholds, Priority, Evaluation, Verdict, Check, OcrLine,
                  OnlineState/StatusRead, FlaggedPlace and flagFor (restaurant flags, matched like samePlace),
                  IdleRules/IdleStep/ReturnArea/ScoreContext and returnAreaFor (drop-off area)
app/   Android
  service/OfferAccessibilityService.kt  event loop: find Uber windows, read, score, show, log
  service/CardReader.kt    accessibility tree -> the offer card's texts and its top edge
  service/ScreenReader.kt  screenshot + ML Kit on-device OCR (fallback, API 30+)
  service/BadgeOverlay.kt  the black verdict card / compact pill (TYPE_ACCESSIBILITY_OVERLAY)
  service/NahCopy.kt       every verdict word and reason string (the brand voice)
  service/ServiceState.kt  in-process state shared with the UI, including the diagnostics log
  service/CrashLog.kt      the last crash's stack trace, saved on the phone, shown in Diagnostics
  service/ReaderWatch.kt   "nah.meter stopped reading" notification if the reader stops mid-shift
  service/OnlineClock.kt   Uber online or offline (as Uber's screen last said) and today's online
                           time and sessions (a day starts at 4am, shiftDayStart), kept on the phone;
                           Home shows both
  service/TripClock.kt     Uber's earnings figure: when it last went up (a delivery paid) and today's
                           rises; the idle minutes the idle-aware rules score with; Home's pay rows
  service/Voice.kt         says the verdict out loud ("nah. 14 an hour"), on-device TTS, on the
                           accessibility volume (Uber moves the navigation volume, and the media
                           volume during its offer sound). The user's level is a gain on the voice
                           itself (Android's media volume curve, `gain`); while the reader is on the
                           accessibility volume goes to its top for the verdict, then back. Setting
                           only the stream level did nothing over Bluetooth (absolute volume plays
                           every step above 3 at full strength) or with the reader off. Test buttons
                           pass `restart = true`; speed, voice and ducking from the settings; silent
                           at 0% and on calls.
                           With the Toronto voice on (default), the word is a recorded line from res/raw
                           (ElevenLabs, "nah fam.") played before the TTS rates; a clip that won't
                           play falls back to TTS
  service/ReadingTileService.kt, PauseReceiver.kt  pause / resume from the shade (tile, notification)
  service/PriorityTileService.kt  "Strict on $/hr / $/km" tile: flips the strict rate from the shade
  data/                    DataStore settings (incl. flagged restaurants, IdleMode and IdleRules), Room offer
                           log (last 2000, v5), CSV export
  ui/Nah.kt                design tokens (Mono/Daylight), Geist, components
  ui/MainActivity.kt       the four tabs: Home, History (LogScreen), Rules (ThresholdsScreen), Settings
  ui/HomeScreen.kt         power button, today's overview (with time online in Uber, what Uber paid, $ per
                           online hour today and in the last 2 hours, minutes since Uber paid), app
                           tiles (DeliveryApps; Uber's says Online or Offline), rules strip
  ui/SettingsScreen.kt     Settings and its pages (incl. Flagged restaurants); PermissionsScreen.kt holds
                           the setup steps and Diagnostics
  ui/VoiceScreen.kt        Settings → Voice: what it says (3 lines), which verdicts, volume, speed, voice
  ui/SetupScreen.kt        the five setup steps (Welcome, Your apps, Your rules, Permissions, Test it); first run and Settings → Run setup again
```

Kotlin packages are still `dev.edmel.offerchecker.*` (the old name); the `applicationId` is
`app.nahmeter`. Don't rename packages without a reason; it touches every file.

## How reading works (learned from real devices)

- Uber shows offers as a **pop-up window over other apps**, often with only its floating bubble
  otherwise on screen. The "windows changed" event for it carries no package name, so the service
  config has **no `packageNames` filter**; filtering happens in code.
- **Uber hides the offer's text from accessibility.** The main path in practice is the screenshot
  reader: `takeScreenshot` (no recording prompt) cropped to Uber's windows, ML Kit text
  recognition, then `OfferParser.cardFromOcr`. It runs at most about once a second.
- **Android Auto** (2026-12-11): the offer shows as a notification on the car screen, and the phone
  may show no pop-up (screen off or locked). The service also takes notification events
  (`typeNotificationStateChanged`) and reads Uber's only: title, text, expanded text and lines,
  and the car screen's own title and text (CarAppExtender), through `OfferParser.notificationCard`
  (splits "·", "•", "|", each line once) into `parse`. The verdict is said and logged as
  "Offer: … (notification)"; there's no card on the phone to dock to, so no verdict card. If Uber's
  card is on the phone too, the screen reader shows the verdict card but doesn't say the same offer
  again within 90 s (`ANNOUNCED_MS`), nor follow it with a grey read. Every Uber notification is
  logged ("Uber notification", with "phone in car mode (Android Auto)" when it is): the offer
  notification's real wording isn't known yet, so the notification tests are shapes, not real
  cases; replace them from a pasted log. Android only sends this event for a new notification
  (not an update to one already posted); if offers turn out to be updates, a
  NotificationListenerService (one more permission) is the next step.
- Trip lines come as "23 min (11.5 km) total", "1 hr 1 min (14.6 km) total" and, on "Add a
  delivery" add-on cards, "+ 13 min (+ 3.5 km) total" with "+ $5.10": the add-on's numbers are what
  it adds, flagged `Offer.addOn`. "Delivery (3)" sets `Offer.orders`; a multi-order offer
  adds 2 min per order for waiting on food (`Thresholds.perOrderWaitMin`, decided 2026-10-29), so
  2 orders score 4 min longer than Uber's time. The verdict card doesn't show "×2".
- Minimum pay goes by the card (decided 2026-11-02, `Thresholds.minPayFor`): 1 order $5.50,
  2 orders $9, 3 or more $12, and add-ons their own $4 ($0 skips it; until then add-ons skipped the
  minimum, decided 2026-10-28). A stack under its minimum reads "Under $9 for 2 orders".
- Uber's pay always includes the estimated tip ("including estimated tip") and the card never says
  how much of it is tip, so the app can't know it. The **tip cushion** (`Thresholds.tipCushion`,
  $ per order, off by default, decided 2026-11-02) is the courier's own allowance for a tip that
  doesn't come or gets taken back: that much per order comes off the pay before every rule and
  rate, like the unpaid extra km. It's a big lever (on the 2026-10-30/31 log, $2 per order cut the
  median 2-order offer from $13.88/hr to $8.83/hr), so it stays off unless the courier sets it.
- OCR mangles text. The parser tolerates: `$1l.59` and `$1159` (look-alike letters, dropped decimal
  point), stray symbols before `$`, `(` read as `C`, missing spaces or brackets (`1 hr12 min`),
  `l hr 3 min` (Uber's "1" reads as l or I). Uber always shows cents. A trip line with an hours word
  but no readable hours number is `can't read.`: the minutes alone once scored 63 min as 3
  ($270.80/hr), and "1 hr12 min" as 2 ($190.40/hr). A trip faster than 100 km/h is a misread
  time, also `can't read.`, and so is one over 4 hours (`MAX_HOURS`): a glyph against the "1"
  once made "1 hr 4 min" 11 hr 4 min ($1.72/hr, 2026-11-01).
- **Pay is the dollar amount in the tallest text** in the band above the trip line, never the
  largest value: pages behind the pop-up have their own dollar amounts.
- The restaurant and drop-off area are the lines between the trip line and the card's button
  (Accept/Match); OCR place lines must start between just left of the trip line's left edge and its
  middle, so map labels beside the card stay out on both sides ("ort" left, "brt"/"Pai" right, which
  were once logged as the restaurant). Uber wraps long restaurant names; the following lines with a
  bracket belong to the name ("(Yonge" / "Street)", "(Richmond Hill)"), since the area never has
  one. The route icon read as a letter ("9 ", "P ", "o ", "b ") and Uber's "Orders have the same
  drop-off" are dropped. They're stored with each logged offer and shown in the Log's detail sheet.
- The log (Room v5, the last 2000 offers; 200 kept less than one night) keeps Uber's own minutes
  (`cardMinutes`), the drive-back km (`extraKm`) and the tip cushion taken off (`tipCushion`)
  beside the scored `minutes`, and since v5 the idle minutes (`idleMin`), the drive-back minutes
  and area (`returnMin`, `returnArea`) and the idle-aware bar and verdict (`barHourly`,
  `idleVerdict`). History shows Uber's minutes and a "Scored as 70 min · 26.6 km · on $23.48"
  line, and rescores from `cardMinutes` (with the logged drop-off, idle minutes and hour), never
  from the scored minutes (that added the drive back twice). CSV: `minutes`/`km` as on Uber's
  card, `scored_minutes`/`extra_km`/`tip_cushion` what the rates use
  (`dollars_per_hr = (pay − tip_cushion) × 60 / scored_minutes`,
  `dollars_per_km = (pay − tip_cushion) / (km + extra_km)`), then at the end `idle_min`,
  `return_min`, `return_area`, `threshold_hr`, `idle_verdict` and `suspect` (over $3/km, a
  restaurant cut off inside its brackets, or a drop-off with no area). New columns go at the end.
  Offers logged before a version leave its columns blank.
- Whether a restaurant is open can't be checked (no internet). Instead the courier flags one from
  the Log's detail sheet ("Slow pickup", "Was closed"; `PlaceFlag`, kept in DataStore), and later
  offers whose restaurant matches (`flagFor`: `samePlace`, so OCR slips still match, but each
  location is its own) show and say the flag. "Flagged: …" never reads back as a place (`NOT_A_PLACE`).
- The verdict card is excluded from OCR (`badge.screenRect`) so the app never reads itself.
- The log holds each offer once: a card equal (pay, minutes, km, ×2) to the last logged offer, or
  to one logged in the last 30 min, still gets its verdict but isn't logged again
  (`OfferDao.addIfNew`). Uber re-shows the same card after you leave and come back. So is one with
  the same restaurant and drop-off (both read) within 60 s, whatever its numbers: OCR re-scans.
- One verdict per card (decided 2026-10-29): a screenshot read counts only when the next read
  agrees (a grey read in between doesn't break the pair), so a one-off misread ($19.04 read as
  $9.04) never shows or replaces a verdict. The verdict comes about 1 s after the card. Re-reads of
  the same card (same minutes and km) are ignored until the card has been gone for 600 ms.
  Accessibility text is exact and counts at once.
- The verdict stays up as long as Uber's card does (no timer, decided 2026-10-29): it goes when
  the card has been gone for 600 ms (closed or accepted), or when tapped. While a card is up the
  reader looks every second even without Uber events (a still screen sends none), or the verdict
  could outlive the card.
- **Online or offline** comes from Uber's own words (screenshots, 2026-11-01): online is "You're
  online", "Finding trips" or the Trip Planner's "GO OFFLINE"; offline is "You're offline", "Ready
  to go?", "Go Online" or the map's big "GO" button (`OfferParser.onlineStatus`, whole lines only;
  lines saying both give nothing). Read only from Uber's windows (visible accessibility text, or the
  screenshot when it was cropped to Uber), never while an offer card is read; an offer card itself
  counts as online. A change counts once two reads agree, and is logged as "Uber: online" with the
  line that showed it. `OnlineClock` keeps the state and today's online time (a day starts at 4am,
  so a 5pm–3am shift is one day; Home's Today counts from 4am too). Pausing or the reader
  stopping ends the session (unknown until Uber is seen again). If Uber goes offline by itself while
  it isn't on screen, the time keeps counting until Uber is next seen offline.
- **Uber's earnings figure** ("$124.40" above its map, screenshots 2026-11-01) is the only sign
  of a trip ending: it goes up when a delivery pays (`OfferParser.uberEarnings`: only on a screen
  that also says online or offline, exactly one standalone amount with cents, "+$2.50" boosts
  skipped). Read like the online state (Uber's windows only, two reads agree) into `TripClock`:
  the first read is a baseline, a rise is "Uber paid" (and restarts the idle time), a fall back to
  no lower than before the last rise takes that rise back as a misread, a bigger fall is Uber
  starting its figure again, and a rise over $100 is a new baseline, not pay. Home's "Paid by Uber"
  is the rises nah.meter saw since 4am. A tip added later also counts as a rise.
- **Idle-aware rules** (the findings PRD, decided 2026-11-05; `Thresholds.idle`, off by default,
  Rules → Off / Compare / On, `IdleMode`). Idle minutes are since Uber last paid, or since Uber
  was first seen online this session; unknown (not seen online) keeps the courier's own bar.
  - The $/hr bar steps down: 10 min $14, 25 min $12 (the floor), each 5 min sooner from 10pm to
    5am, never above the courier's own. Add-ons keep the courier's bar: they come mid-trip.
  - A strict $/hr up to $2 under the bar (`mehBand`) is meh., not nah.
  - The drop-off's area (the part after its last comma, `returnAreaFor`) adds its drive back
    (North York, Thornhill 0 and home; Markham, Richmond Hill, Vaughan, Concord 15; Scarborough,
    Woodbridge, Maple 20; Toronto 25; Stouffville, Mississauga 30 min), km at the offer's own pace,
    only on trips over the extra km rule's "over N km" (a "…, Toronto" drop on a short trip isn't
    downtown). Other or unread areas keep the % rule.
  - A meh. stack ending in a home area is bet! once it clears the floor (`homeStackBonus`).
  - Compare shows the fixed rules' verdict with "New rules: bet! · bar $14" under it (the pill:
    "new bet!"); the voice says only the card's verdict. Both verdicts go in the log.
- Accepted vs passed isn't known yet (nah.meter sees the screen, never the tap). To learn it from
  real text, the log has "After the card (4 s / 12 s)" entries: Uber's text after each read card
  goes. Build accepted/passed tracking (and % active) from those pastes, not from guesses.
- Card docking: `cardTop` comes from the accessibility node, else from OCR (pay line top minus
  1.4× its height), else from Uber's pop-up window top; unknown means the top of the screen.
  The verdict card sits `DOCK_GAP_DP` (20dp) above it; the OCR estimate runs about 8dp low, so
  that leaves a visible gap (8dp left none).
- The overlay window uses screen coordinates (`FLAG_LAYOUT_IN_SCREEN`) and re-measures itself after
  layout. Without that, Android places it below the status bar and the card covers Uber's card by
  exactly the status bar's height (seen on a Pixel 11).

## Changing the parser or scorer

- Every fix starts from real text: add a test using the exact lines from the user's diagnostics
  log (Settings → Permissions → Diagnostics → Copy). Existing tests named after dates or offers are real cases;
  keep them passing.
- The PRD's eight scoring cases in `ScorerTest` are acceptance criteria. Exactly meeting a
  threshold passes. Comparisons are exact (`BigDecimal`); rounding is for display only, half-up.
- Kotlin test strings: escape `$` before a letter (`"\$I1.59"`), or it becomes a template.

## UI and copy

- The product is written **nah.meter** (the wordmark is "nah", the square red stop, "meter").
  `nahmeter` stays only in package, file and CSV names (`app.nahmeter`, `nahmeter.apk`).
- Tokens live in `ui/Nah.kt` and come from the design system's `tokens.json`. The verdict card
  and pill are black in both themes; colour only ever means a verdict.
- The verdict card: the word and the strict rate on top ($/hr, or $/km when strict on $/km; the
  pill shows the same); under them the reason (17sp semibold, `cardSoft`: "Under your $20",
  "Under $5.50 minimum", "Under $9 for 2 orders", "Add-on · Under $4 minimum", "Short on $/km",
  "Clears your $20"; strict on $/km: "Under your $1/km",
  "Short on $/hr", "Clears your $1/km"; idle-aware: "Under $14 · waited 18 min", "Just under your
  $17.50", "Clears $12 · waited 30 min", "2 orders ending in North York") and the other rate in its
  own chip (`cardChip`). A drive back from a listed area adds a `cardSoft` line, "+30 min back from
  Stouffville" (`NahCopy.driveBackLine`). Which rate goes where comes only from `NahCopy.rates`.
  Nothing under 15sp.
- Comparing the idle-aware rules adds a white 17sp line, "New rules: bet! · bar $14"
  (`NahCopy.compareLine`), under the flag line if any.
- A flagged restaurant adds a white 17sp line under the reason, "Flagged: slow pickup" or
  "Flagged: was closed" (`NahCopy.flagLine`); the pill puts "slow pickup" after the rate, and the
  voice says it after the rates in every voice mode. It's the courier's own note: it never changes
  the verdict word or its colour.
- Verdict words are lowercase: **nah.**, **meh.**, **bet!** and **can't read.** (bet! is the only
  exclamation mark). In chips the stop or mark becomes a dot before the word; in running text the
  words drop it ("bet, meh or nah"). Use `NahCopy` for every verdict string, never inline text.
- Voice: short, plain, sentence case, no emoji or exclamation marks (the bet! verdict aside). Never
  "Accept" or "Decline".
- The Toronto voice's recorded lines are slang ("nah fam.", "meh, your call fam.", "bet, say less!",
  "mans can't read that. check it yourself."), word for word in `NahCopy.clipLine`; keep that in
  step with `res/raw/verdict_*.ogg` (mono Ogg Vorbis, ends trimmed, about −17 LUFS). The slang is
  for the voice only: the card and the rest of the app keep the plain words. A recorded line never
  tells the courier to take or pass an offer.
- No helper text that restates a label or a visible state ("Tap to pause" under a power button). Add a
  line only for a reason, a warning, a step or a number.
- The overlay is classic Views (not Compose); `TypefaceSpan(Typeface)` needs API 28, so use the
  local `FontSpan`.
- Accessibility: verdicts are polite live regions with a spoken description (`NahCopy.spoken`);
  touch targets at least 44dp; text meets 4.5:1 in both themes.

## Debugging an on-phone problem

Ask the user to wait for an offer, then open **Settings → Permissions → Diagnostics → Show → Copy diagnostics**
and paste it. Its header says what Uber last showed (`Uber status: online since 15:08 · …`). The
log shows Uber coming on screen (its area, and which app it popped up over) and leaving, but not
other apps opening and closing; Uber going online or offline, with the line that showed it; the
card's lines read by each method; and each verdict with its source. A grey verdict logs the card text it saw. Each spoken verdict logs a
`Spoke:` entry: recording or phone voice, how long it took, and what got in its way (another app
taking audio focus, the volume changed under it, cut off by the next verdict). Entries are
`[yyyy-MM-dd HH:mm:ss] - title` with one `- detail` line each (`LogEntry`); log through
`ServiceState.log(title, details…)`, never a run-on line with `|` separators. Errors go in as
`LogEntry.error(title, throwable)`. The log is saved on the phone (`files/diagnostics.log`, last
150 entries) so it survives restarts, and a crash writes its own `Crash` entry before the app dies. Before debugging, check
that the first line's version matches the latest release.

For "nah.meter keeps stopping", the same copy ends with **Last crash** (the stack trace, kept on the
phone by `CrashLog`). The reader itself runs every step through `guarded`, so an error there is
logged as "Error in …" instead of closing the app. The screenshot reader runs about once a second
for as long as Uber is open, so it frees every bitmap as soon as it's done (a leak there crashes
the app after a few hours online).

Android turns an accessibility service off after it crashes, and only the user can turn it back
on. If the reader stops (crash, or `onUnbind`/`onDestroy`) within 15 min of Uber being on screen,
`ReaderWatch` posts a notification that opens Accessibility settings; it clears when the reader
connects again.

## Working conventions

- Every change goes through a pull request (see Branches and pull requests).
- Commit messages: a short imperative subject, then why. Keep commits focused.
- Don't commit build output, keystores, `local.properties` or `.idea/`.
- After changing core, run the core tests. After changing the app, let CI build it before
  telling the user it works, and say plainly what was and wasn't verified on a phone.
