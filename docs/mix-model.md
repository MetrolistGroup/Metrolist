# Mix model

Mix needs to know where the beats and bars of a song are. A small neural network finds them. It ships in the app as `shared/src/commonMain/composeResources/files/mix/beats.mbm`, and `MixBeatModel.kt` runs it in Kotlin on one thread. There is no native library, so it works on every CPU that runs the app.

[BeatWeave](https://github.com/adrielGGmotion/BeatWeave) turns the decoded song into a spectrogram, passes it to the model in blocks of 30 seconds, and turns the answers into beats, bars and a tempo. The input is 1,500 frames of 20 ms with 128 mel bands. The output is two numbers per frame, one for a beat and one for a downbeat, and a positive number means yes.

## Layers

The model has 1,355,682 parameters and needs about 870 million multiplications for a block.

1. Batch norm on each band, folded into a scale and a shift.
2. A 3x3 convolution, then two pairs of a 3x3 depthwise convolution and a 1x1 convolution. Each step halves the number of bands. The channels go 12, 24, 32.
3. A dense layer turns each frame into 64 features.
4. Four frames become one token of 160 numbers. Six transformer blocks with 4 heads and rotary positions run on the 375 tokens. Attention cost grows with the square of the number of tokens, so grouping four frames makes it 16 times cheaper.
5. A dense layer turns tokens back into frames and adds them to the features from step 3.
6. A depthwise convolution over 7 frames and a dense layer sharpen the timing.
7. A dense layer gives the two outputs. The beat output is the sum of both, because every downbeat is a beat.

## Accuracy

GTZAN has 999 clips that none of these models saw in training. A beat counts when it is within 70 ms, and the first five seconds are skipped.

| Model | Parameters | Beats (F-measure) | Downbeats (F-measure) | Tempo within 4% |
| --- | --- | --- | --- | --- |
| Metrolist | 1.4 million | 88.6 | 73.0 | 81.3 |
| Beat This! `small0` | 2.1 million | 88.4 | 77.2 | 81.0 |
| Beat This! `final0` | 20 million | 88.9 | 78.8 | 81.8 |

A song with a wrong downbeat still blends on the beat, but the bars of the two songs may not line up. The transition editor can correct that.

## Training

The model learned from human annotations and from the answers of the Beat This! `final0` model on the same songs. The songs come as spectrograms from the [Beat This! dataset](https://zenodo.org/records/13922116), so no audio is involved. The [notices](../shared/src/commonMain/composeResources/files/licenses/beatweave/NOTICE.md) list the sources and licenses.

The training scripts are in [Downbeat](https://github.com/MetrolistGroup/Downbeat).

## Replacing the model

Replace `beats.mbm` with the file `export.py` writes and change `MODEL_ID` in `AutomixEngine.kt`. The ID is stored with every analysis. Songs that already have an analysis keep it, so change `SONG_ANALYSIS_KEY_SUFFIX` in `SongAnalysisEntity.kt` too if they should be analyzed again.

## File format

All numbers are little endian. The file starts with eight 32-bit integers: `0x4d424d31`, the three channel counts, the features per frame, the token width, the number of heads and the width of the hidden layer. The weights follow in the order of the layers above, and the number of transformer blocks comes right before the blocks. Each weight matrix has one float scale per row, then int8 values row by row, then one float bias per row where the layer has biases. The reader multiplies the scales in once when it loads the file.

Three layers are plain floats without a row scale or bias. The scale and then the shift for the 128 input bands come right after the header. Each transformer block starts with a gain for each number of the token before the attention, then another set before the dense layers. One more such set follows the last block. Inside a block the order is query, key, value, merge, expand and contract, and only the last two have biases.

## Vocal detection

Auto checks for competing voices near the start and end of a song. Mix downloads the 129 KB `vocals.mbm` file from [Downbeat v2](https://github.com/MetrolistGroup/Downbeat/releases/tag/v2) on first use and keeps it for offline analysis. The model reads the outer 30-second spectrograms that the beat detector already computed. Two convolutions extract frequency patterns. Eight temporal convolutions look across neighboring frames. Each output covers 100 ms.

Training used vocal estimates from [Open-Unmix HQ](https://zenodo.org/records/3370489) on 284 tracks. The model learned to predict the average vocal mask in the 200 Hz to 4 kHz range. Sustained instruments can also score highly. These scores describe likely vocal activity and do not identify singers.

The `vocals` column in `song_analysis` stores one byte per waveform sample. Values 1 through 255 encode scores between zero and one. A zero byte marks missing coverage. Auto adds a penalty of one second for each second where both scores reach 0.31. When comparing vocals, Auto skips a candidate if either song lacks a prediction at any sampled point in the fade. A timed fade can extend beyond the incoming song's vocal predictions even when the planned beats fit. If the vocal detector is unavailable, Mix saves the beats and key and Auto still uses loudness and phrase boundaries. Mix can add missing scores later from cached audio without rerunning beat detection. This also applies to analyses saved before the upgrade.
