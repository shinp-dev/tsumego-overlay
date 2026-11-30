# Tsumego Overlay

Personal Android app for standalone 9×9 / 13×13 life-and-death problem practice. Do not use during competitive games. The app is separate from Igo Review Overlay and has application ID com.shinpstudio.tsumego.

- Manual black/white analysis buttons; automatic target and search-region selection.
- Original lightweight legal-move adapter and group selection. Uses dcnn-eval value and policy heads to shortlist moves and re-evaluate promising candidates.
- No network permission; WebView loads only APK assets. No model download on the phone.
- Estimates, not proven solutions. Ko history is not visible in a screenshot; ko, seki and long ladders may be misjudged. Time budgets are soft.
- Reuses Shinp Studio's board detection, overlay calibration and position presets.

## Personal build (Windows PowerShell)

Requires Node.js/npm, Android SDK 36, Java 17 or a compatible AGP 9.2.1 JDK, and Gradle 9.4.1 (the existing Igo Review Overlay wrapper is usable).

Run:

    powershell -NoProfile -ExecutionPolicy Bypass -File prepare-model.ps1
    & D:\igo-review-overlay\gradlew.bat -p . :app:assembleDebug

The first command obtains the published dcnn-eval@3.0.1 bundle through npm, checks its value/policy API and a legal-candidate smoke test, and copies it into app/src/main/assets/dcnn.js. Subsequent builds reuse the existing local file. Gradle refuses to build if the model is missing. The actual package availability and compatibility must be verified on the build machine.

Upstream: https://github.com/d180cf/dcnn-eval . No explicit redistribution license was found. The upstream JS/weights are not committed to this public repository; keep the resulting APK for personal use. Do not redistribute it without confirming permission.
