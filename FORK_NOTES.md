# Alder Minimal — first test build

Personal design fork of [Alder](https://github.com/aradhyas8/Alder), based on upstream commit `8b7ccbbf0075d0c693231e661091e2d736002a5d` (1.4). Original GPL-3.0 license, attribution, sources and notices are retained.

## What changed

- Home now uses a full-height, multi-shelf poster layout with readable headings, bright artwork, and a title/status caption on the focused card. Continue Watching is a landscape shelf.
- Home no longer loads a new fullscreen hero image for every focus change. The underlying catalog, profile and watch-progress code still operates.
- The primary top navigation uses plain, compact controls. Discover, Live and addon-specific pages are under More, when enabled. Press OK to navigate instead of switching pages when hovering.
- Search opens at the query field using the system keyboard where available; the included remote keyboard remains usable with Down. The result pane uses full-height rows and a shorter search debounce, and retains voice search where available, result ranking and recent searches.
- The TV application ID is `dev.alder.velvetrhythm` and the launcher name is temporarily **Alder Minimal**. This should allow installing it separately from the original. It uses the fork's release endpoint; upstream crash submission is disabled.
- The player, source resolver, manual stream selection and P2P implementation were not modified.

## Build and test

In GitHub's Actions tab, enable workflows for the fork if necessary. Run the Android workflow on `main`. Its compile/lint/test step must pass before it uploads the `Alder-Minimal-test` artifact. Download the artifact zip, extract `Alder-Minimal.apk`, and sideload that APK to an ARM Android TV. Sign in with the TV app's normal Stremio flow. Test with legally available media and add-ons.

This APK is a first-test build, not a production release: CI's default debug signing key may be different on future runs. A stable release signing setup is needed before publishing or upgrading continuously. The build process does not include the upstream private signing key or require any Stremio credentials.

## Review checklist on the television

1. Home: see multiple row headings/shelves; use Up/Down and Left/Right; Back from a card returns to navigation.
2. Continue Watching: check the wide cards, caption, status and progress; navigate past the first screenful and open a title.
3. Search: enter a title with the system and built-in keyboards, review results, try voice input if available, clear the query and navigate between the two result rows. Check that Back returns from search.
4. More: check optional destinations are accessible and respect the existing tab visibility settings.
5. Playback: Play auto-selects a compatible source; holding OK still offers manual sources; watch progress and resume behave normally. Original Alder should still launch separately.

The source changes were reviewed and resource XML validated, but the local Gradle build could not download dependencies in the editing environment. The first GitHub Actions run will be the first real compile/test attempt. No physical Android TV testing has taken place. Other pages, including the detail and player interfaces, are still largely upstream designs in this initial pass.
