# MODULI Android Native Shell Rebuild Kit

This folder is a generic Android shell source used to compile the native bridge that MODULI's browser APK builder embeds. It is not itself the final APK for a MODULI project.

## Install into your existing GitHub repository

1. Download this ZIP and `MODULI-permissions-fixed.html`.
2. In Termux, open the local clone of `mnonike/build-tool-apk` and unzip this archive **into the repository root**, allowing it to replace the existing Android source and workflow files. This ZIP has the project files at its top level; there is no extra enclosing folder.
3. Replace the existing `MODULI-fixed (1).html` in the repository root with `MODULI-permissions-fixed.html`, keeping the filename `MODULI-fixed (1).html`. Alternatively, keep the new filename `MODULI-permissions-fixed.html` at the root.
4. Commit and push to `main`, or open GitHub Actions and manually run **Build MODULI Native Shell and Ready HTML**.
5. Download the `moduli-permissions-shell-ready-html` workflow artifact. Replace your local MODULI editor HTML with that artifact. It contains the newly compiled native shell.

## What this kit does

- `MainActivity.java` is synchronized with the Java source template inside the fixed MODULI HTML. It includes permission request/status, Settings, contacts/calendar/media actions, and Android 14 selected-media reporting.
- The base manifest contains only INTERNET. MODULI's APK patcher adds each project's detected/selected permissions when it creates that project's APK.
- The base runtime config has optional device features disabled; the MODULI exporter overlays each project's own runtime configuration.
- The GitHub Actions workflow builds the Android shell with JDK 17 and Android SDK 36, checks the required DEX bridge markers, embeds the built APK into the fixed HTML, and uploads the ready HTML artifact.

## Validation boundary

The HTML's JavaScript and the source archive have been checked in this workspace. This workspace has no Android SDK or Gradle installation, so the Android compilation must occur in the GitHub Actions run. A successful Actions run proves compilation and shell embedding; install and test an APK exported from the resulting HTML on a physical Android device before distribution.
