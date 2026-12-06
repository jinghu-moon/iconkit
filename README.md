# IconKit

Android Jetpack Compose icon packs with static Kotlin `ImageVector` APIs.

- [Architecture](docs/01-iconkit-architecture-design.md)
- [Implementation and test plan](docs/02-iconkit-tdd-implementation-tasks.md)

## Build and verify

Install JDK 25, Android SDK Platform 37.2, Build Tools 37.0.0, Rust through rustup, and PowerShell 7. The Gradle wrapper and version catalog pin the Android toolchain. The Rust toolchain file pins Cargo and rustc.

Run the same baseline checks as CI:

```powershell
pwsh -File scripts/check-phase0.ps1 -ProbeMissingArtifact
```

The checks build the Android sample, publish the fixture AARs into `build/maven`, and compile two standalone Android consumers in temporary directories. Each consumer takes one pack from the local Maven repository and runs a Compose screenshot and an R8 release build. Reports are available in `build/reports/iconkit/phase0`.

The verified baseline uses Gradle 9.8.1, AGP 9.4.1, Kotlin and Compose compiler 2.5.0, Compose BOM 2026.12.00, and Paparazzi 2.0.0-alpha05.1. It uses `minSdk 24`, `compileSdk 37.2`, `targetSdk 37`, and Java 17 bytecode. The current Compose dependencies declare a minimum compile SDK of 37.1.

## Upstream assets

Replay the recorded Tabler version with:

```powershell
pwsh -File scripts/sync-upstream.ps1 -lib tabler -Sparse
```

IconKit's own code is available under the [MIT license](LICENSE). Tabler notices accompany its pack sources and binaries.
