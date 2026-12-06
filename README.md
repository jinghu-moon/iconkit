# IconKit

Android Jetpack Compose icon packs with static Kotlin `ImageVector` APIs.

- [Architecture](docs/01-iconkit-architecture-design.md)
- [Implementation and test plan](docs/02-iconkit-tdd-implementation-tasks.md)

## Build and verify

Install JDK 25, Android SDK Platform 37.2, Build Tools 37.0.0, Rust through rustup, and PowerShell 7. The Gradle wrapper and version catalog pin the Android toolchain. The Rust toolchain file pins Cargo and rustc.

Run the public checks used by CI:

```powershell
pwsh -File scripts/check-phase1.ps1
```

The checks generate the complete Tabler outline and filled packs, publish their AARs into `build/maven`, and build standalone Android consumers. They also compare resvg with Android Compose and verify unused icon removal in R8 release APKs and AABs. Reports are available in `build/reports/iconkit/phase1`. With the local Custom assets mounted, add `-IncludePrivate` to verify the two Custom styles and their private Maven publication.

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

The verified baseline uses Gradle 9.8.1, AGP 9.4.1, Kotlin and Compose compiler 2.5.0, Compose BOM 2026.12.00, and Paparazzi 2.0.0-alpha05.1. It uses `minSdk 24`, `compileSdk 37.2`, `targetSdk 37`, and Java 17 bytecode. The current Compose dependencies declare a minimum compile SDK of 37.1.

## Upstream assets

Replay the recorded Tabler version with:

```powershell
pwsh -File scripts/sync-upstream.ps1 -lib tabler -Sparse
```

IconKit's own code is available under the [MIT license](LICENSE). Tabler notices accompany its pack sources and binaries.
