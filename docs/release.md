# Release build

`./gradlew :app:assembleRelease` writes a signed APK only when a gitignored `keystore.properties`
exists at the repo root; without it the build stays unsigned and debug builds are unaffected.
Versioning lives in `app/build.gradle.kts` (`versionCode`/`versionName`).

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
