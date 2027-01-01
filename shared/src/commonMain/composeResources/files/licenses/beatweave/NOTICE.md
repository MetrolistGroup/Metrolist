# Mix notices and provenance

[BeatWeave 0.10.0](https://github.com/adrielGGmotion/BeatWeave/tree/v0.10.0) supplies the analysis and learned-beats libraries. Its MIT license is in `LICENSE`.

Metrolist trained its own model, `files/mix/beats.mbm`. It learned from the answers of the `final0` model of [Beat This!](https://github.com/CPJKU/beat_this/tree/b95c8ab0c58c2d9fcfd40508ae8dffbc05ac4f5c) by Francesco Foscarin, Jan Schlüter and Gerhard Widmer, and from their [beat annotations](https://github.com/CPJKU/beat_this_annotations/tree/v1.0). The MIT license in `licenses/beat-this-MIT.txt` covers both.

Metrolist fine-tuned the same network for `files/mix/edges.mbm` with the human annotations and predictions from `beats.mbm`.

The training features came from the [Beat This! Spectrograms for Beat and Downbeat Tracking](https://zenodo.org/records/13922116) by Jan Schlüter and Francesco Foscarin, under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Metrolist reduced them to 8 bits and used only some of their pitch and tempo variants. The app contains no training spectrograms.
