# Pantry

An Android app for what's in the house: pantry, fridge and freezer stock with expiry dates,
barcode scanning, minimum amounts that top up a shopping list, and a list that goes back into
stock after shopping. Everything is stored on the phone for now; a backup file can be saved
from Settings.

Built with Kotlin and Jetpack Compose (Java 17, minSdk 26, target 36). Installed through
Stone Apps (cstone1983/app-builder), which builds `:app:assembleRelease` unsigned and signs it.

- Unit tests: `./gradlew :app:testDebugUnitTest`
- Release check, as app-builder runs it: `./gradlew :app:assembleRelease`
- Keep `versionName` plain dotted numbers and `versionCode` below 1000; app-builder adds its
  run number to both.
