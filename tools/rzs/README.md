# CGI RZS / FTL port — reference preparation only

The application still runs dcnn-eval. Do not confuse this preparation with a completed engine replacement.

Source: https://github.com/rockmanray/rzone/tree/325e0ecd506dfebd547a9d7329829a9d8c1b7b12 (GPL-3.0 repository, separate model redistribution terms need checking).
2025 implementation: https://github.com/rlglab/study-LD-RZ .

Verified upstream configuration: 19x19 FTL, C51 input features, 5x64 residual architecture. Two Caffe2 protobuf files are required: prediction graph and initialization weights. The graph contains Conv, SpatialBN, Mul, Add, Relu, Sum, FC, Flatten, Softmax and Tanh. The prediction graph is fixed to the original board geometry by the FC heads. The native CGI build requires Boost, Caffe2/CUDA and x86-specific compiler flags. This is not an Android-compatible executable.

## Local model preparation

From the repository root:

    powershell -NoProfile -ExecutionPolicy Bypass -File tools/rzs/prepare-ftl.ps1
    python -m pip install numpy onnx
    python tools/rzs/convert-ftl.py .personal-rzs/Zero19_5Bx64_FTL.pb .personal-rzs/19_FTL_weight.pb .personal-rzs/ftl19.onnx

The downloads are pinned to a commit and verified against the actual upstream Git blob SHA. The converter is a proposed restricted Caffe2 inference converter; the full weight blob could not be retrieved by the development connector, so actual conversion and numerical parity are NOT yet tested. It fails on unsupported initialization operators or unexpected graph structure instead of silently substituting weights.

## Requirements for actual replacement

- Port the exact C51 feature generation and FTL value interpretation, and compare inference against the reference CGI model.
- Preserve the original 9/13 board edge semantics: a 19x19 fixed model cannot be directly fed 9x9 or 13x13, nor is zero-padding alone equivalent. Validate a 19x19 masked representation or use a compatible trained model.
- Port RZS proof search, legal move generation, ko handling, goal and crucial group selection; the official solver takes those explicitly in JSON.
- Validate the screenshot fixture and a held-out suite with known solutions, not only a synthetic legal-move smoke test.
- Build and run an offline arm64 Android engine and then replace the existing engine, retaining recognition and controls.
- Keep the private model assets outside the public repository. The existing app is intentionally unchanged until the replacement is validated.
