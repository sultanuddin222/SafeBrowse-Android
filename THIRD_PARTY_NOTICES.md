# Third-party model and runtime notices

## EraX Anti-NSFW v1.1 — YOLO11 Nano

The detector checkpoint is published by EraX AI at:

https://huggingface.co/erax-ai/EraX-Anti-NSFW-V1.1

Model card: https://huggingface.co/erax-ai/EraX-Anti-NSFW-V1.1

The model card identifies this checkpoint as Apache License 2.0 and lists the detection classes as anus, make_love, nipple, penis, and vagina. The exact checkpoint used by CI is pinned to repository revision:

5884c5e9c5b2be9296be1493c6c07b877be509bd

Checkpoint SHA-256:

2df45339e529097f2aaca26fb5a56a0e8f01bafa0ded4cec6cc48ff3aba84eb2

The PyTorch checkpoint is converted to ONNX during the GitHub Actions build. The checkpoint itself is not bundled in the Android app.

## ONNX Runtime

The Android application uses ONNX Runtime Android 1.32.0, distributed under the MIT License:

https://github.com/microsoft/onnxruntime

## Existing TensorFlow Lite classifier

The app also continues to use the pinned Yahoo Open NSFW-derived TFLite classifier already used by earlier SafeBrowse releases. Its binary is downloaded and verified by the Android build workflow.
