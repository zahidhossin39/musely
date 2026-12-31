## Musely 4.2.0

**What's new**
- **In-app updates (no browser needed)**: When a new release is out, tap **Update** on the floating banner or in **Settings → App updates** to download right inside Musely with a live progress bar and **Cancel** button
- **SHA-256 verification**: Automatically checks the published `.sha256` checksum before handing the APK to Android's installer
- **One-time permission auto-resume**: After allowing *"Install unknown apps"* the first time, coming back to Musely opens the installer automatically
- **Signed release APKs**: Starting with `v4.2.0`, releases are signed with a persistent release keystore so every future in-app update installs smoothly without losing your library or playlists *(if updating from an older debug-signed build like `v4.1.0`, uninstall the old copy once before installing `v4.2.0`)*
- **Optional browser fallback**: A quiet **Open in browser** link stays available inside Settings if your device restricts in-app installs

**Install:** download `Musely.apk` (or `musely-4.2.0.apk`) below, verify the `.sha256` checksum if desired, open the APK on your phone, and allow installs from your browser if asked.
