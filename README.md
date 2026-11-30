# 詰碁オーバーレイ

9路・13路の個人用詰碁練習アプリ。盤面認識、黒白ボタン、位置プリセットは従来通り。
旧dcnn-evalとRZS変換試作を廃止し、既存KataGo v1.17.2のJSON analysisモードと独自の局所フレーム生成に変更。
外壁色は自動・殺し・活きで切替可能。2眼が作れない外部成分は埋めない。元の石を変更せず2線の余白を保ち、盤面外周を維持。黒白の探索範囲を双方制限し、外壁の面積をコミで相殺。
死活等価性・コウ・正解率・実機速度は未検証。通常対局では使わないこと。

## Windows build

Sibling checkout of https://github.com/shinp-dev/igo-review-overlay is required (default: ../igo-review-overlay). Reuse its checksum-verified ARM64 CPU engine, locally built OpenCL binary if available, and standard g170 b6c96 model. No downloads on Android.

    powershell -NoProfile -ExecutionPolicy Bypass -File prepare-model.ps1
    .\gradlew.bat :app:testDebugUnitTest :app:assembleDebug

The model/engine are bundled into the APK, not duplicated in this Git repository. Upstream source and licenses: https://github.com/shinp-dev/igo-review-overlay . Framing concept reference: https://github.com/kaorahi/lizgoban/blob/master/src/tsumego_frame.js (independent Java implementation).

## Experimental tuning
- Select b6c96 or Lionffen b24c64 in settings. The latter is obtained on the build PC from https://katagotraining.org/extra_networks/ and bundled with a locally recorded checksum (not a publisher-authenticated hash). The standard model remains the default until small-board accuracy is verified.
- Compact framing is optional; it preserves initial liberties and nearby board edges but can change escape routes. The default retains two lines.
- Early termination requires three consecutive reports with the same top move, >=150 root visits, >=80% of visits for the top move and a >=2 point score gap. This is not a proof and can be disabled.
- Handicap scoring bonus is explicitly disabled for synthetic positions; evaluation emphasizes score difference rather than already-decided win probability.

## Performance
KataGo starts when the overlay opens. The JSON analysis NN buffer is explicitly sized to the actual board (9 or 13), with exact dimensions required, rather than the engine default maximum. Only the first PV move is returned. Completed identical analyses with at least 150 visits are cached in memory for the current overlay, keyed by all relevant settings; short/early-terminated or empty results are not cached. Search budgets and existing early-stop thresholds are unchanged. Device speed and GPU retuning for exact dimensions require measurement.
