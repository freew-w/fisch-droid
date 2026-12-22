# Release build

`./gradlew :app:assembleRelease` writes a signed APK only when a gitignored `keystore.properties`
exists at the repo root; without it the build stays unsigned and debug builds are unaffected.
Versioning lives in `app/build.gradle.kts` (`versionCode`/`versionName`).

## Auto-update

The app checks GitHub's latest release on launch and offers a one-tap update: it downloads the
release APK, verifies the published SHA-256 digest, the package name, a higher `versionCode` and
that the signing certificate matches the installed app, then hands it to the system installer
(`update/` package). Consequences for releasing:

- Bump `versionCode` on every release — the check compares the release tag's `versionName`
  (`v1.5.0` > `1.4`), but the installed APK's `versionCode` is the final gate.
- Users must have installed an APK signed with the same release key, or the signature check
  refuses the update.
- Prerelease tags (`-beta` etc.) are never offered.

## R8

R8 keep rules go in `app/src/main/keepRules/*.keep` (AGP 9 location), not `proguard-rules.pro`.
Release R8 optimization runs over everything (`optimization { enable = true }`).

Do **not** add a `packageScope`, e.g. `setOf("androidx.**", "kotlin.**", "kotlinx.**")`. A scoped
build installs but dies before the first screen with:

```
java.lang.IllegalAccessError: Class kotlin.collections.d extended by class y6 is inaccessible
```

R8 repackages the scoped classes to the default package but still narrows the superclass access to
package-private, and only a device run shows it — lint, unit tests and `assembleRelease` all pass.
