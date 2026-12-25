# Mix notices and provenance

[BeatWeave 0.10.0](https://github.com/adrielGGmotion/BeatWeave/tree/v0.10.0) supplies the analysis and learned-beats libraries. Its MIT license is in `LICENSE`.

[Beat This!](https://github.com/CPJKU/beat_this/blob/b95c8ab0c58c2d9fcfd40508ae8dffbc05ac4f5c/README.md#license) covers its code and published model weights under the MIT license in `licenses/beat-this-MIT.txt`. Mix downloads BeatWeave's int8 ONNX conversion of the `final0` model separately. [Model provenance](final0-int8-provenance.json) records the upstream revision, conversion, download URL and checksums.

[ONNX Runtime 1.22.0](https://github.com/microsoft/onnxruntime/tree/v1.22.0) runs the model locally. The MIT license in `licenses/onnxruntime-MIT.txt` covers the bundled Java and JNI bindings and the separately downloaded native library.
