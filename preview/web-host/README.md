# IconKit Picker web interface

The Gradle picker plugin packages the static Vite build and provides `/api/packs` and the versioned catalog paths at runtime. See the [Android consumption instructions](../../README.md) to launch it from an app project.

```console
npm ci
npm run test:unit
npm run build
```

The repository's `scripts/check-phase2.ps1` starts a real picker from an independent Android build and runs the Chromium end-to-end test. Install the test browser once with `npx playwright install chromium`.
