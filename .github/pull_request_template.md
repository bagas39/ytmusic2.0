## Summary

Describe what changed and why.

Fixes #

## Type of Change

- [ ] Bug fix
- [ ] New feature
- [ ] Refactor or cleanup (no behavior or visual changes)
- [ ] Documentation or CI

## Verification Checklist

- [ ] `./gradlew -p buildSrc test` passes
- [ ] `./gradlew testDebugUnitTest verifyRoborazziDebug` passes (run `recordRoborazziDebug` only when UI visuals intentionally change)
- [ ] `./gradlew assembleDebug assembleRelease lintDebug` passes
- [ ] Any WebView JavaScript or CSS stays compatible with Android 7.0 (`minSdk 24` / Chromium 51: strict ES5 JS, no `:has()`, `inset:`, or flexbox `gap:`)
- [ ] Checked on phone and/or Android TV when modifying UI layouts or D-pad focus behavior

## Screenshots or Recordings

Attach before/after screenshots or screen recordings if UI changed.
