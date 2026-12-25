# AI models

Downloaded by Gradle (`downloadModels`) into `app/src/main/assets`; not committed.

| Model | Use | Input / output | Licence |
|---|---|---|---|
| MediaPipe `selfie_multiclass_256x256` | Person, hair, face, accessories | Run through MediaPipe Tasks; 6 confidence masks | Apache-2.0 |
| MiDaS v2.1 small (`model_opt.tflite`, isl-org release v2_1) | Monocular depth | 1x256x256x3 float, ImageNet-normalised / 1x256x256x1 inverse depth | MIT |

Hair edges are refined with a colour guided filter, not a dedicated matting network.
