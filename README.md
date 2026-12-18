# MODULI Native Shell Build Project

This project compiles the Android WebView shell that MODULI embeds in its in-browser APK exporter. It is a reusable native shell template, not the finished APK for a particular MODULI project.

## Build with GitHub Actions (no Android Studio required)

1. Place the project files at the root of the `mnonike/build-tool-apk` repository.
2. Place the fixed MODULI editor HTML at the repository root as either `MODULI-permissions-fixed.html` or `MODULI-fixed (1).html`.
3. Commit and push to `main`, or manually run **Build MODULI Native Shell and Ready HTML** from the repository's Actions tab.
4. Download the `moduli-permissions-shell-ready-html` artifact. Replace your working MODULI editor HTML with that file.

The workflow builds the updated Java source with JDK 17 and Android SDK 36, checks that the compiled DEX contains the permission bridge, embeds the APK into the MODULI HTML, updates its integrity hash, and adds the native-shell version marker that unlocks APK export for supported native features.

The `moduli-updated-native-shell-apk` artifact is the generic shell build. It is not the final app APK for your project. The final APK is created from inside MODULI after using the shell-ready HTML and configuring your project.

## Important

- The base shell manifest contains only INTERNET; MODULI adds project-specific Android permissions during export.
- `READ_EXTERNAL_STORAGE` is capped at Android 12L (API 32), and legacy `BLUETOOTH` is capped at API 30.
- Keep your existing release-signing key backed up in MODULI. The generic shell is debug-signed by GitHub Actions; MODULI applies the project's own signing flow to each exported app.
- Install and test the final APK on an Android device before distributing it.

See `README-MODULI-NATIVE-SHELL.md` for the full rebuild and validation notes.
