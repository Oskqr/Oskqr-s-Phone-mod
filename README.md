# Handset - phone mod for Minecraft 26.2 (Fabric)

Written from scratch. The original `strenthphone` jar was only inspected (see `docs/AUDIT.md`); none of its code,
icons, model or wallpapers were copied. The artwork is my own.

**To get the mod file, read `HOW_TO_GET_THE_JAR.md`.**

## What is in this folder
- the Fabric mod project (`src`, `build.gradle`, `gradlew`, ...), Java 25
- `relay/` the server that makes friends, messages and calls work. You host it. Node 20+.
- `core-tests/` 136 protocol tests (crypto, key pinning, Opus, jitter buffer, JPEG, group calls, a full run against the real relay)
- `dev-tests/` a compile and logic check of the mod against stand-ins for the Minecraft API
- `docs/` audit of the original, and API notes for 26.2

## Using the phone
- There is no item to craft or carry. The phone is always with you: press **P** any time you are in a world, on any server or in singleplayer.
  **H** hangs up a call. Both keys can be changed in Controls under "Handset".
- The mod is client-side only. It never talks to the game server, so it works on servers that do not have it installed.
  (Some servers have their own rules about client mods, so check those if a server is strict.)
- Apps: Phone, Messages, Video, Camera, Contacts, Photos, Clock (clock, stopwatch, timer, alarm), Compass (waypoints), Settings.
- Camera, Photos, Clock, Compass and Settings work on their own. Messages, Phone, Video and Contacts need a relay.

## Turning on messages and calls
1. Run the relay (`relay/README.md`) behind HTTPS where your friends can reach it.
2. Phone -> Settings -> enter `wss://your.relay/v1/ws`, optionally a passphrase for your keys, "Turn on and connect".
   Nothing connects before this. Offline-mode Minecraft accounts cannot use it.
3. Contacts -> add a friend by exact name (they must have connected to the same relay once), accept requests there.
4. Compare the **safety number** with your friend (Contacts -> their name) and mark them verified.
   If a friend's keys ever change you are warned and sending stops until you accept.

## Calls
- **One-to-one:** Phone or Video app -> Call / Vid. Voice has no echo cancellation: use headphones.
- **Group calls:** Phone app -> **Group** tab (audio) or Video app -> **Group** (video). Pick 2 to 5 online friends, so up to 6 people.
  **Everyone must be friends with everyone else**, otherwise the relay refuses (it needs to know each pair has exchanged keys).
  Invited people get a "Join" prompt. People cannot be added after the call has started, and the call ends when one person is left.
  Each person has their own encryption key, shared privately with the others, and new keys are made whenever someone leaves, so
  a person who left cannot listen to what comes after.
- **Video** sends your game view (about 8 small frames a second). While the phone screen is open the picture freezes, so close the
  phone to show the world.
- **Selfie camera in video calls:** tap "Selfie camera" in the call screen. Your game camera switches to front view (so your
  character's face is what gets sent) until you tap it again, the call ends, or you leave the world. Your own view is flipped too while it is on.

## Privacy, in short
Text, photos and call audio/video are end-to-end encrypted. The relay can see who talks to whom, when, message and frame sizes,
and IP addresses. Your Minecraft access token never leaves your computer except to Mojang. Calls go through the relay, so friends
never see each other's IP address.

## How it differs from the original
No automatic connection, no hidden second server, no DNS-over-HTTPS tricks, no signing with your Mojang profile key,
keys can be passphrase-protected, friends' keys are pinned and changes are blocked until you accept them.

## Not built (honest list)
- A phone you can see in your hand: that needs an item, which would not work on servers without the mod, so the phone is a full-screen UI opened with P.
- Share (nearby players) and Store apps. Emoji. Case colours. Photo wallpapers (there are 6 gradient wallpapers).
- Adding people to a group call after it started. Contact avatars. Voice notes, read receipts, typing indicators.

## Testing status (be aware)
- Passed here: 136 protocol tests including real Opus voice and JPEG video through the relay, a three-person group call with key
  rotation, and Mojang-style login against a mock session server; 19 relay group-room tests; a compile of the whole mod against
  stand-ins for the Minecraft API plus 30 logic tests (`dev-tests`).
- **Not done:** compiling and running inside real Minecraft 26.2, Mojang's real session server, a real microphone and speakers,
  and looking at the screens. Expect to fix a few small things on first build.
