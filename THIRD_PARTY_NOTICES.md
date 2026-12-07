# Third-party notices

## UVR MDX-Net 9482 LiteRT model

Vocal Studio downloads `UVR_MDXNET_9482.fp16acc.tflite` on demand from the following upstream repository (the model file is not bundled in this source ZIP):

- Repository: https://huggingface.co/gyoom-sa/UVR-MDX-LiteRT
- Pinned revision: `05028818488250752f150d9ff8f75f5f012691f7`
- Model file: `UVR_MDXNET_9482.fp16acc.tflite`
- Upstream repository license: MIT (see the `LICENSE` file in the repository)
- Upstream model card credits the UVR MDX-Net work and the LiteRT conversion. Preserve upstream notices when redistributing model weights.

RMusic verifies the downloaded file against this SHA-256 before running inference:

`2a07e11db13a11ca4900a54b4a316ef67931e993a6a3d19444bccbbeb9b445ee`

The model predicts the vocal stem; RMusic derives the instrumental stem as the residual of the input mix minus the predicted vocals. The FFT/STFT and reconstruction code in RMusic is an independent Kotlin implementation of the documented model I/O contract.

## TensorFlow Lite runtime

Vocal Studio uses `org.tensorflow:tensorflow-lite:2.17.0`. Refer to the upstream TensorFlow Lite repository and its bundled license/notice files for runtime licensing.

## JTransforms

Vocal Studio uses `com.github.wendykierp:JTransforms:3.2` for single-precision FFT transforms. Refer to its upstream repository and bundled license for the applicable BSD license and notices.


## SADIE II D1 HRTF measurements

RMusic bundles a compact, resampled subset of measured horizontal-plane HRIR data from subject D1 (Neumann KU100) of the SADIE II Database, developed by the AudioLab at the University of York. The selected measured responses are redistributed in a derived binary bank for the app's binaural virtual-speaker renderer.

- Source database: https://www.york.ac.uk/sadie-project/database.html
- Release used as source: SADIE II v2-2 (18 June 2024)
- Dataset DOI: https://doi.org/10.5281/zenodo.10886409
- Required paper reference: https://doi.org/10.3390/app8112029
- Dataset licence: Apache License 2.0; see `licenses/Apache-2.0.txt`.
- Copyright and attribution: University of York, AudioLab; original SADIE II measurements by Cal Armstrong, Lewis Thresh and Gavin Kearney.

The bundled file is a compact selection and resampling of measured HRIRs, not the full SADIE II database and not a personalized HRTF. The data is supplied without warranty under the upstream licence.


## RMusic HRTF implementation notes

The renderer treats a stereo PCM signal as two virtual frontal loudspeakers. Each input channel is convolved with the measured near-ear and far-ear HRIRs, then the binaural result is blended with the dry stereo signal according to the HRTF intensity setting. The virtual loudspeaker separation is adjustable from 30° to 120°.

Only two-channel PCM streams at 32,000, 44,100, 48,000, 88,200 or 96,000 Hz are processed. Mono, multichannel or unsupported sample-rate streams bypass the custom HRTF stage. This is a generic D1 dummy-head profile, not a personalized measurement, 3D object renderer or head-tracking system. Headphones are recommended; loudspeakers can acoustically crossfeed the two channels and weaken the binaural effect.



## ZYX visual concepts (Henry Wizzrd)

- Upstream: https://github.com/henrywizzrd/zyx
- Upstream license: MIT. The upstream notice is preserved in `licenses/ZYX-MIT.txt`.
- RMusic 1.32.45 recreates a subset of the documented ambient-theme concepts (Smoke, Snow, Sakura, Aurora, Rain, Neon and Starry) using native Jetpack Compose Canvas drawing. It does not bundle ZYX React Native/Expo source or dependencies.


## RMusic player visual reference

- Upstream: https://github.com/kushagrasinghx/RMusic
- Upstream license: GNU GPL-3.0.
- Player screen reference reviewed: `sharedUi/src/jvmSharedMain/kotlin/com/music/RMusic/ui/player/NowPlayingScreen.kt`, commit `a085ac6fa7690f017f10ad49a22992c68061cd5f`.
- RMusic 1.32.46 uses a native Compose adaptation of the visible player hierarchy and interaction pattern, bound to RMusic's own `Track`, `PlayerVM` and Media3 audio service. The RMusic `sharedUi` source tree, streaming engine, backend endpoints, graphics assets and app identity are not bundled in this release.
- If a future release copies or modifies upstream RMusic source files, preserve their GPL-3.0 copyright/license notices and provide Corresponding Source for the combined work.


## Songle · marcadores de coro para Best Part

- Servicio/API: https://widget.songle.jp/ y https://widget.songle.jp/docs/v1?lang=en
- RMusic 1.32.50 consulta los endpoints públicos documentados de búsqueda de canciones y de estructura de coro (`/api/v1/songs/search.json` y `/api/v1/song/chorus.json`).
- La aplicación solo envía título/artista y lee los metadatos y timestamps devueltos; nunca sube, decodifica ni analiza el archivo de audio local para Best Part.
- La cobertura depende de que Songle tenga una entrada registrada para la canción y su versión. No hay un timestamp garantizado para todas las pistas.
