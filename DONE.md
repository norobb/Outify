# Spotify Jam

## What was done

Starting, the member list, the shared queue, leaving and ending already existed and were not changed.

- Fixed: removing a member used the playback session id instead of the Jam's id.
- Fixed: `spotify:socialsession:` links were silently ignored; they now open the join preview.
- New: outside a Jam, the Jam sheet has a "Jam link" field with "Join", and "Scan QR code" (takes a photo with the camera app, reads it, deletes it). No new dependency, no camera permission. Only Jam links and Spotify short links are accepted.

## Try it

Rebuild the native library first (`buildLibrespot.sh`, or your usual script); without that the APK does not contain the kick fix.

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-universal-debug.apk
```

Then: Home → Jam card → paste a link or scan a QR code.

## Checked (no device)

- `cargo test -p librespot-ffi jam`: 34 passed.
- `:app:testDebugUnitTest`: 156 tests, 0 failures (includes link parsing and decoding a generated QR code).
- `:app:assembleDebug` with freshly built arm64-v8a and armeabi-v7a libraries, and `:app:minifyReleaseWithR8`.

## Still to check on the phone

- Start a Jam; a second account joins by tapped link, pasted link and QR photo, in both listening modes.
- Members appear; the host removes a guest, also while playback is on another device.
- A guest adds a track and the host sees it.
- A guest leaves; the host ends the Jam.
- A camera photo of a QR code on a screen is recognised. Try it with "Don't keep activities" too: the result is then expected to be lost.
- README still calls joining "buggy". There is no known symptom, so nothing was changed for it.

## Not possible without an official Spotify interface

- I found no public Web API for Jam (search excerpts only, 2026-12-23). Outify uses internal `social-connect` endpoints, which Spotify can change at any time.
- Joining by tapping phones (Bluetooth) or over the same Wi-Fi is not part of Outify.
- According to Spotify, hosting and joining remotely require Premium.

## Left out

Live scanner, QR from the gallery, share button, invites by guests, removing or reordering queued songs, translations, version bump, release.
