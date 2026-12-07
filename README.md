# IconKit

Android Jetpack Compose icon packs with static Kotlin `ImageVector` APIs.

- [Architecture](docs/01-iconkit-architecture-design.md)
- [Implementation and test plan](docs/02-iconkit-tdd-implementation-tasks.md)

## Build and verify

Install JDK 25, Android SDK Platform 37.2, Build Tools 37.0.0, Rust through rustup, and PowerShell 7. The Gradle wrapper and version catalog pin the Android toolchain. The Rust toolchain file pins Cargo and rustc.

Run the public checks used by CI:

```powershell
pwsh -File scripts/check-phase4.ps1
```

The checks generate Tabler outline and filled, Lucide, all six Phosphor weights, Lobe Icons, Devicon, both flag-icons ratios, and the reviewed theSVG assets. They publish AARs into `build/maven`, build standalone Android consumers, compare resvg with Android Compose, verify R8 removal of unused icons in release APKs and AABs, and exercise the browser picker. Reports are available in `build/reports/iconkit`. With the local Custom assets mounted, add `-IncludePrivate` to verify both Custom styles and their private Maven publication.

## Android consumption

Add the local IconKit Maven repository to your project's dependency repositories. Select the packs you need in the app module:

```kotlin
dependencies {
    implementation("io.github.jinghu-moon:iconkit-tabler-outline:0.1.0-SNAPSHOT")
    implementation("io.github.jinghu-moon:iconkit-tabler-filled:0.1.0-SNAPSHOT")
}
```

Use the generated Kotlin references:

```kotlin
import com.iconkit.core.KitIcons
import com.iconkit.tabler.outline.Outline
import com.iconkit.tabler.outline.Send

val send = KitIcons.Tabler.Outline.Send
```

### Browse icons from an Android app project

For a local test, publish the picker and export the catalog from the IconKit checkout:

```powershell
.\gradlew.bat :iconkit-picker:publishAllPublicationsToIconkitRepository exportIconCatalog
```

Add the same local Maven repository to the app project's `pluginManagement.repositories` and apply this plugin in the Android app module:

```kotlin
plugins {
    id("io.github.jinghu-moon.iconkit-picker") version "0.1.0-SNAPSHOT"
}
```

Run the picker from the consuming Android project:

```powershell
.\gradlew.bat :app:iconkitPicker -PiconkitPickerCatalogDir=D:/path/to/IconKit/build/generated/iconkit
```

The picker binds to `127.0.0.1`, prints a URL, and opens it in the default browser when supported. Stop it with Ctrl+C. It searches every icon in the resolved pack versions and requests thumbnails as you browse. Supply `-PiconkitPickerConfiguration=demoReleaseRuntimeClasspath` when the app uses that flavor's classpath. For a private Custom pack, export with `-PiconkitPrivate=true exportPrivateIconCatalog` and point the picker at `build/generated/iconkit/internal`.

### Android preview

Run `:sample:assembleDebug` to build the preview with Android rendering and pixel reports. Select packs with `-PiconkitSamplePacks=tabler-outline,tabler-filled`. Add `-PiconkitPrivate=true` to include locally mounted Custom assets in the default preview.

The verified baseline uses Gradle 9.8.1, AGP 9.4.1, Kotlin and Compose compiler 2.5.0, Compose BOM 2026.12.00, and Paparazzi 2.0.0-alpha05.1. It uses `minSdk 24`, `compileSdk 37.2`, `targetSdk 37`, and Java 17 bytecode. The current Compose dependencies declare a minimum compile SDK of 37.1.

## Upstream assets

Replay the recorded Tabler version with:

```powershell
pwsh -File scripts/sync-upstream.ps1 -lib tabler -Sparse
```

To inspect a proposed upstream update, run `pwsh -File scripts/check-upstream-candidate.ps1 -Lib tabler`.
It checks the candidate in a detached worktree and records the lock patch, icon and license changes, and pixel evidence for the changed icons.

## Release staging

From a checkout with the locked upstream assets available, run:

```powershell
pwsh -File scripts/check-pixels.ps1 -Run release-preflight
pwsh -File scripts/stage-release.ps1 -Version 0.1.0 -Sign
pwsh -File scripts/check-phase2.ps1 -StagedVersion 0.1.0
```

Set `ICONKIT_SIGNING_KEY` to the ASCII-armored OpenPGP private key and `ICONKIT_SIGNING_PASSWORD` when the key has a passphrase.
Staging writes the local Maven repository, versioned Pages catalog, Central Portal ZIP, checksums, and release notes to `build/releases/<version>`.
After release approval, verify the namespace in Central Portal, upload the signed ZIP for validation, and deploy the contents of `pages/` to the IconKit GitHub Pages site while preserving previously published catalog versions.
Publish the validated Central deployment, then verify it with `pwsh -File scripts/check-phase2.ps1 -PublishedVersion 0.1.0`.
The external Android consumer resolves the artifacts from Maven Central and uses the picker's default Pages URL.
Correct an already published artifact with a new version and a matching catalog.

IconKit's own code is available under the [MIT license](LICENSE). The Tabler, Lucide, and Phosphor notices accompany each pack's sources and binaries.
