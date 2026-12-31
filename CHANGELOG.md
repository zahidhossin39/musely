# Changelog

All notable changes to **Musely** are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [4.3.0] - 2027-01-01

### Added
- **Offline backup & restore** (`BackupManager`, `SettingsScreen`): export and import playlists, starred tracks, and playback/download settings as a local JSON file with smart track matching so your library survives reinstalls
- **Pinterest image & video downloads** (`PinterestParser`, `MediaStoreSaver.saveImage`): download public Pinterest pins (including regional hosts, slugged links, and `pin.it` short links) directly to `Pictures/Musely` or `Movies/Musely` with **Open image** and **Cover image** options
- **Lightweight X, TikTok & public Instagram Reels video extractors** (`SocialVideoParsers`): zero-dependency, no-login video downloads for X (Twitter) posts/`t.co` links, TikTok videos and short links, and best-effort public Instagram Reels/video posts via `/embed/captioned/` with clear messages for login walls, photo slideshows, and bot checks
- Unit tests across `BackupManagerTest`, `PinterestParserTest`, `SocialVideoParsersTest`, `MediaLinkParserTest`, and `DownloadUiTextTest` (190 tests passing, 0 lint errors, 0 lint warnings)

### Changed
- **Starred tracks pinned first (FIFO)** (`PlaylistStore`, `Library.sortStarredFirst`): starred songs and videos now stay pinned at the top in first-starred-first order
- Updated `Http.kt` with strict HTTPS-only host allowlists for Pinterest, X, TikTok, and Instagram CDNs and `DownloadsScreen`/`SettingsScreen` copy to reflect the new sources and `Pictures/Musely` folder
- Bumped default `versionCode` to `10` and `versionName` to `4.3.0` in `app/build.gradle.kts`

## [4.2.0] - 2026-12-31

### Added
- **In-app APK updater** (`InAppUpdater`, `UpdateBanner`, `UpdateComponents`): inspired by Cadence, downloads release APKs directly inside Musely with a live MB/percent progress bar, immediate stream cancellation, atomic `.part` writes, and verified cache reuse
- **SHA-256 verification before installing**: parses the release's published `.sha256` asset (`UpdateInfo.sha256Url`), fails closed on mismatch or checksum fetch failure, and compares digests in constant time
- **Floating Update Banner** stacked cleanly above the Mini Player on non-Settings tabs (dismissible with **Later**, stays visible during active downloads/verification)
- **Auto-resume after install permission**: opens Android's package installer automatically on `ON_RESUME` once the user enables *"Allow from this source"*
- **Scoped `FileProvider`** (`res/xml/file_paths.xml`, `cache/updates/` only), automatic stale APK cleanup on startup, and an optional **Open in browser** fallback in Settings
- **Persistent release keystore signing** configured in GitHub Actions so future in-app updates share the same signature
- Unit tests (`InAppUpdaterTest` + `AppUpdaterTest` SHA-256 asset check; 170 tests passing across 25 suites)

### Changed
- Bumped default `versionCode` to `9` and `versionName` to `4.2.0` in `app/build.gradle.kts`
- Added `REQUEST_INSTALL_PACKAGES` permission and updated `README.md` and `SECURITY.md` to document in-app updates and checksum verification

## [4.1.0] - 2026-12-31

### Added
- **Double-tap skip on songs & audio-only videos** (`SkipSeek`, `NowPlayingScreen`, `VideoPlayerComponents`): double-tap the left or right half of the album art or video viewport to jump backward or forward with animated side feedback and stacking skips (`+10s → +20s` on a single extra tap within 1.2s)
- **Configurable skip interval** in **Settings → Playback** (`5`, `10`, `15`, or `30` seconds), persisted across restarts and shared between songs and video controls
- **Persistent playback state** (`PlaybackStateStore`, `MainViewModel`): saves and restores your active queue (including duplicate entries and `currentQueueIndex`), current track, playback position, shuffle, repeat mode, and Video/Audio-only mode across restarts, loaded paused so audio never blasts on launch
- **Interactive Up Next queue sheet** (`QueueSheet`, `NowPlayingScreen`, `MainViewModel`): tap the **Up Next** card in Now Playing to jump to any track, reorder upcoming items, or remove tracks (persisted automatically)
- **Swipeable Mini Player** (`MiniPlayer`, `MiniPlayerSwipe`): drag left for **Next** or right for **Previous** with peeking cues, spring snap-back, haptic threshold tick, and TalkBack custom actions
- **Sleep Timer** (`SleepTimer`, `SleepTimerSheet`, `PlaybackService`): `15 / 30 / 45 / 60 min` presets and **End of current track** mode running inside `PlaybackService`, with a live countdown pill in Now Playing, `+5 min` / **Cancel** actions, and optional 10-second gentle fade-out before pausing
- Unit tests covering formatting/search edge cases, `SkipSeek`, `PlaybackStateStore`, `QueueLogic`, `MiniPlayerSwipe`, and `SleepTimer` (162 tests passing across 24 suites)

### Changed
- Bumped default `versionCode` to `8` and `versionName` to `4.1.0` in `app/build.gradle.kts`
- Clamped negative durations and enforced `Locale.US` digits in `formatTime()`, showed `< 1 min` for short non-empty totals in `formatTotal()`, and made `List<Song>.search()` split on any whitespace with `Locale.ROOT` case-folding
- Moved periodic playback state JSON writes off the main thread via a conflated `Dispatchers.IO` channel with monotonic sequence ordering
- Replaced per-frame coroutine launches during Mini Player drag with `mutableFloatStateOf`
- Removed unused `ic_replay_10.xml`, `ic_forward_10.xml`, and unread `targetTrackId` fields

### Fixed
- Preserved unpermitted tracks in mixed saved queues when Videos or Audio permission is temporarily revoked
- Restored `player.volume = 1f` immediately when playback pauses during the final 10 seconds of a Duration sleep timer
- Updated `decodePlaybackStateJson` to reject non-integer `currentQueueIndex` values while preserving duplicate queue entries

## [4.0.0] - 2026-12-01

### Added
- **In-app video player** inside `NowPlayingScreen` (`VideoPlayerComponents`, `VideoPlayback`): tapping a local video opens Now Playing directly in **Video** mode with aspect-ratio-fitted inline playback, smooth poster-to-frame crossfade, tap overlay controls, and double-tap ±10s seeking
- **Video / Audio-only toggle**: pill-shaped Material 3 switch (`VideoModeSwitch`) in the Now Playing top bar so any video can be switched seamlessly between watching video and listening to audio only without interrupting playback
- **Fullscreen landscape mode** (`FullscreenVideoPlayer`): immersive landscape video playback with hidden system bars, auto-hiding transport & scrubber controls, ±10s skip controls, an inline **Audio only** switch, and clean orientation/bar restoration on exit or back press
- **Battery-saving background audio**: leaving the app, locking the screen, minimizing to the Mini Player, or switching to Audio-only disables Media3's video track (`C.TRACK_TYPE_VIDEO`) and clears the surface so audio continues uninterrupted in the background without decoding video off-screen
- Unit tests (`VideoPlaybackTest`) covering video rendering gating, wake-lock rules, fullscreen exit conditions, aspect-ratio clamping, bounded seeking, and video/audio playback messages

### Changed
- Enabled Media3 video + audio decoding with decoder fallback (`DefaultRenderersFactory`) in `PlaybackService` while keeping video decoding disabled by default until a foreground video viewport is visible
- Added `orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden` `configChanges` handling to `MainActivity` so toggling fullscreen landscape never recreates the activity or drops frames
- Updated `MiniPlayer` and `LibraryScreen` video badges and copy to reflect both watching videos and listening in Audio-only mode
- Bumped default `versionCode` to `7` and `versionName` to `4.0.0` in `app/build.gradle.kts`

## [3.5.0] - 2026-11-26

### Added
- Bottom navigation bar with **Home**, **Playlists**, **Downloads**, and **Settings** tabs (`MuselyBottomBar`, `MainTab`); each tab keeps its own album/artist/playlist drill-in, re-tapping a tab returns to its root, and system back returns to Home before leaving the app
- **Settings** tab (`SettingsScreen`) with an inline app-update card, hidden songs & videos management, an app-permissions shortcut, and project links (source code, issue reporting, license)
- Badge on the Settings tab when a newer GitHub release is available
- `NavigationTest` unit tests for tab order, back navigation, and settings/playlists copy
- **Downloads** from YouTube, YouTube Music, and Spotify links (`com.musely.app.download`), powered by NewPipe Extractor `v0.27.1`:
  - Paste a link on the Downloads tab, or **Share** it from the YouTube, YouTube Music, or Spotify app to Musely (`ACTION_SEND` share target, `IncomingShare`)
  - **Audio first**: best AAC stream saved as `.m4a` (remuxed from fragmented MP4 so it can carry tags); Opus/WebM fallback
  - **Video**: H.264 video and AAC audio merged on-device into `.mp4` with `MediaMuxer` (`MediaRemuxer`), capped at 360p/480p/720p/1080p, with a pre-muxed fallback
  - Single tracks plus YouTube playlists and Spotify albums/playlists (up to 300 items), with an option to save them straight into a Musely playlist
  - Spotify tracks are read from Spotify's public embed data and matched on YouTube Music by title, artist, and duration (`TrackMatcher`); Spotify audio is never downloaded or decrypted
  - Title, artist, album, and cover art written into M4A/MP4 files (`Mp4Tagger`), so downloads appear correctly in Musely and other players
  - Files saved through `MediaStore` to `Music/Musely` (audio) and `Movies/Musely` (video) and picked up by the library automatically
  - Ranged, resumable transfers with automatic stream-link refresh (`ChunkedDownloader`), two downloads at a time, cancel/retry, and persisted download history (`DownloadCenter`)
  - Foreground `dataSync` service with a progress notification and "Cancel all" action (`DownloadService`)
- Post-download options: a "Downloaded" snackbar with **Options**, plus a sheet to play, add to a playlist, add to Liked Music, share, view file info, delete, or remove from the list (`DownloadActionsSheet`)
- **Downloads** settings for default format (Audio/Video) and video quality, and an "Open-source licenses" entry
- [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) documenting bundled libraries and that release APKs are distributed under GPL-3.0 terms
- Unit tests for link parsing, Spotify embed parsing, track matching, stream selection, MP4 tagging, download history, and download UI text

### Changed
- Moved playlists out of the Home section chips into the dedicated **Playlists** tab (`PlaylistsScreen`)
- Moved the app updater from the Home top bar into Settings; `UpdateSheet`/`UpdateTopBarButton` are replaced by `UpdateCard`
- Bottom bar steps aside while the keyboard is open so text fields stay visible
- `INTERNET` is now also used for downloads; added `FOREGROUND_SERVICE_DATA_SYNC` and `POST_NOTIFICATIONS` permissions
- `PlaylistStore.shared()` provides one process-wide store so background downloads and the UI never overwrite each other's playlist edits; library rescans no longer prune tracks saved moments earlier
- Enabled core library desugaring (`desugar_jdk_libs_nio`) and added R8 keep rules required by NewPipe Extractor
- Bumped default `versionCode` to `6` and `versionName` to `3.5.0` in `app/build.gradle.kts`

## [3.0.0] - 2026-11-13

### Added
- **Videos** tab and direct video-as-audio playback via `MediaStore.Video.Media` (`loadVideos`, `videoTrackId`, `trackUri`) streamed through the audio-only `ExoPlayer` service without copying or extracting audio files
- Playlist, **Liked Music** starring, multi-word search, hide/unhide, and device deletion support for video tracks, with `All` / `Songs` / `Videos` filter chips in `AddSongsPickerSheet`
- Collision-free `"trackKeys"` (`"a:<id>"` / `"v:<mediaId>"`) JSON serialization alongside backward-compatible `"songIds"` and permission-aware pruning in `PlaylistStore`
- Video thumbnail/frame artwork extraction in `ArtCache` (`loadForVideo`, `loadVideoFrame`), `PlaylistArtwork`, `MiniPlayer`, `NowPlayingScreen`, and notifications (`CoverBitmapLoader`)
- Video audio-track inspection (`METADATA_KEY_HAS_AUDIO`) in `FileInfoSheet`, silent/unsupported audio track warnings (`MainViewModel.PlaybackMessages`), and `STATE_ENDED` / `STATE_IDLE` play recovery
- Android 13+ `READ_MEDIA_VIDEO` and Android 14+ `READ_MEDIA_VISUAL_USER_SELECTED` permission onboarding and `"Select more"` refresh flow
- Unit tests for video indexing/search, key encoding/pruning, video collage pairs, format helpers, and playback error/warning logic (`LibraryTest`, `PlaylistStoreTest`, `PlaylistLogicTest`, `DetailTest`, `FormatTest`, `VideoAudioReviewTest`)

### Changed
- Positioned `SnackbarHost` in the top overlay layer of `MuselyApp` so warnings and action feedback appear above `NowPlayingScreen` as well as library screens
- Fixed Android 10 (`RecoverableSecurityException`) deletion retry in `PlaylistSheets` so external media is actually deleted after confirmation
- Ignored `MediaStore.UNKNOWN_STRING` placeholders in `resolveVideoTitle` and used `ic_video` across empty/hidden video states
- Bumped default `versionCode` to `5` and `versionName` to `3.0.0` in `app/build.gradle.kts`

## [2.0.0] - 2026-11-13

### Added
- Custom playlists with YouTube-Music-inspired 2×2 cover artwork collages, multi-song add, track reordering, rename, and delete (`PlaylistStore`)
- Pinned **Liked Music** system playlist backed by starred songs across library, detail, and Now Playing views
- GitHub Releases auto-updater (`AppUpdater`) with top-bar update icon, unobtrusive availability badge, SemVer comparison, 403/429 HTML redirect fallback, and browser handoff via `Intent.ACTION_VIEW`
- Per-song management actions (`SongActions`): File Info sheet (`MediaStore` and `MediaMetadataRetriever` metadata), Hide/Unhide from library, and user-confirmed Delete from device storage
- Unit tests covering playlists, metadata formatting, and update checking
- Repository hygiene, community health/governance docs, issue/PR templates, `CODEOWNERS`, and `dependabot.yml`

### Changed
- Declared `INTERNET` permission (scoped solely to `zahidhossin39/musely` GitHub Releases update checks) and `WRITE_EXTERNAL_STORAGE` (`maxSdkVersion="29"`) for user-confirmed file deletion on Android 8.0–10
- Hardened `.github/workflows/build.yml` with persistent release keystore signing (`RELEASE_KEYSTORE_*` secrets with debug fallback for PRs/forks), `lintDebug`, test/lint report artifacts, canonical `Musely.apk` alongside `musely-<version>.apk`, and `.sha256` checksums
- Updated default `versionCode` to `4` and `versionName` to `2.0.0` in `app/build.gradle.kts`

## [1.0.0] - 2026-11-12

### Added
- Unit test suites covering album art sampling/scaling/caching (`AlbumArtTest`), library grouping and search (`LibraryTest`), and album/artist detail models (`DetailTest`)
- Standard, round, adaptive, and monochrome/themed launcher icon mipmaps generated from `Logo/musely.png`

### Changed
- Updated welcome screen emblem scaling to fill its container cleanly without letterboxing
- Refined adaptive launcher icon background bleed across all screen densities
- Improved notification and MediaSession cover artwork scaling and negative-lookup cache retry handling (`ArtCache.clearMissing`, `CoverBitmapLoader`)

### Fixed
- Cover artwork loading across Songs, Albums, Album Detail, Mini Player, Now Playing, Up Next, and playback notifications using MediaStore thumbnails, embedded audio picture frames, official album URIs, and legacy fallbacks

## [0.2.0] - 2026-11-12

### Added
- Rebranded the application from Waveloop to **Musely** (`com.musely.app`)
- Material 3 light and dark color schemes built from Musely Violet (`#6755EF`) and Musely Lime (`#F4FF90`)
- Onboarding welcome screen with audio permission request and app-settings recovery path
- Time-of-day library greeting, real-time multi-word search, and filter chips for Songs, Albums, and Artists
- Album and artist detail screens with track sorting, duration totals, Play, and Shuffle actions
- Floating mini player with live progress indicator and full-screen Now Playing view with breathing artwork, morphing play button, shuffle/repeat controls, and Up Next queue peek
- Automated GitHub Actions workflow to build release APKs and publish `v*` tag releases

## [0.1.0] - 2026-11-12

### Added
- Initial Android project skeleton (originally named Waveloop, `com.waveloop.player`) with Jetpack Compose UI, MediaStore library loading, in-memory search, and background Media3 `PlaybackService`
- MIT `LICENSE` and initial GitHub Actions build workflow

[Unreleased]: https://github.com/zahidhossin39/musely/compare/v4.0.0...HEAD
[4.0.0]: https://github.com/zahidhossin39/musely/compare/v3.5.0...v4.0.0
[3.5.0]: https://github.com/zahidhossin39/musely/compare/v3.0.0...v3.5.0
[3.0.0]: https://github.com/zahidhossin39/musely/compare/v2.0.0...v3.0.0
[2.0.0]: https://github.com/zahidhossin39/musely/compare/v1.0.0...v2.0.0
[1.0.0]: https://github.com/zahidhossin39/musely/compare/v0.2.0...v1.0.0
[0.2.0]: https://github.com/zahidhossin39/musely/compare/0361685...v0.2.0
[0.1.0]: https://github.com/zahidhossin39/musely/compare/659d5f5...0361685
