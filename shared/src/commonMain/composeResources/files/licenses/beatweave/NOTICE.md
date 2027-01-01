# Mix notices and provenance

Metrolist trained `vocals.mbm` on vocal activity estimates from [Open-Unmix-Pytorch UMX-HQ 1.0.1](https://zenodo.org/records/3370489) by Fabian-Robert Stöter and Antoine Liutkus, released under the MIT license. The app downloads the detector from [Downbeat](https://github.com/MetrolistGroup/Downbeat). It includes no Open-Unmix code, weights or training recordings.

[BeatWeave 0.10.0](https://github.com/adrielGGmotion/BeatWeave/tree/v0.10.0) supplies the analysis and learned-beats libraries. Its MIT license is in `LICENSE`.

Metrolist trained the original beat detector, `baseline.mbm`. It learned from the answers of the `final0` model of [Beat This!](https://github.com/CPJKU/beat_this/tree/b95c8ab0c58c2d9fcfd40508ae8dffbc05ac4f5c) by Francesco Foscarin, Jan Schlüter and Gerhard Widmer, and from their [beat annotations](https://github.com/CPJKU/beat_this_annotations/tree/v1.0). The MIT license in `licenses/beat-this-MIT.txt` covers both.

Metrolist fine-tuned that checkpoint for two tasks and publishes the models in [Downbeat](https://github.com/MetrolistGroup/Downbeat). The full-song model in `beats.mbm` learned from human annotations and Beat This! `single_final0`. The edge model in `edges.mbm` learned from the annotations and the original detector.

Metrolist trained `bars.mbm` on predictions from `baseline.mbm` and human annotations for GuitarSet, Ballroom, JAAH and Hainsworth.

The training features came from the [Beat This! Spectrograms for Beat and Downbeat Tracking](https://zenodo.org/records/13922116) by Jan Schlüter and Francesco Foscarin, under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Metrolist reduced them to 8 bits, cropped excerpts and varied speed, gain and frequency balance. The app contains no training spectrograms.
