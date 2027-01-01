# Mix model

Mix uses two sets of weights for the same beat detector. For songs longer than a minute, the fast pass uses `edges.mbm` to find beats and bars near the start and end. For songs up to a minute long, inconclusive results and full scans, Mix uses `beats.mbm` for the whole song. The analysis worker loads one model at a time and runs it in Kotlin on one CPU thread.

[BeatWeave](https://github.com/adrielGGmotion/BeatWeave) turns the decoded song into a spectrogram, passes it to the model in blocks of 30 seconds, and turns the answers into beats, bars and a tempo. The input is 1,500 frames of 20 ms with 128 mel bands. The output is two numbers per frame, one for a beat and one for a downbeat, and a positive number means yes.

## Downloads

Mix fetches each model on first use from [Downbeat v2](https://github.com/MetrolistGroup/Downbeat/releases/tag/v2). The [Glyphmind installer](romanization.md#downloads-and-storage) resumes interrupted transfers, verifies the size and SHA-256 digest and keeps the model outside the playback cache. Mix checks installed files before using the network. Missing models wait for a permitted connection under the Mix mobile data setting. Playback can use saved analyses or a timed crossfade while it waits.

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

The full-song comparison used the same 913 GTZAN clips for both models. Screening for possible duplicates and overlaps removed 86 clips before training. Six more clips lacked downbeat labels. The scorer skips the first five seconds for beat and downbeat F1 and allows a timing error of 70 ms. Tempo accuracy uses the median beat interval.

| Full-song model | Beat F1 | Downbeat F1 | Tempo within 4% |
| --- | ---: | ---: | ---: |
| Original | 88.75 | 72.82 | 80.72% |
| Retrained | 89.13 | 73.18 | 81.71% |

The paired 95% interval for the beat F1 gain was 0.04 to 0.74 points. The intervals for downbeat F1 and tempo accuracy included zero. The table uses the Python scorer. Running the Kotlin detector and BeatWeave peak picker on the same features changed each average by less than 0.01 points. Both comparisons measure predictions before the app fits a tempo grid.

A song with a wrong downbeat still blends on the beat, but the bars of the two songs may not line up. The transition editor can correct that.

## Transition analysis

A separate comparison used the same window positions and peak rules as the app. It measured beat predictions before tempo fitting. The first and last 30 seconds of each song contributed seconds 3 through 29, limited to regions with annotations and at least three labeled downbeats. The comparison averaged the ends of each song before averaging songs.

On 85 eligible songs from HJDB, Candombe, TapCorrect and Beatles, the edge model improved beat F1 from 72.68 to 73.40 over the original detector. A paired bootstrap over songs gave a 95% interval of +0.08 to +1.38 points for the change. Downbeat F1 rose from 59.68 to 59.93, with an interval of -0.84 to +1.25 points. That change is inconclusive.

The edge model lost 0.40 beat F1 points on whole songs in its own evaluation. The new full-song model trained on a different split. On 45 eligible validation songs, it lost 1.41 downbeat F1 points at song edges against the edge model. Mix keeps the two passes separate.

## Training

Both models started with the original weights. The full-song model trained for 4,200 steps on 6,618 excerpts from 3,366 tracks across 14 collections. It learned from human annotations and Beat This! `single_final0`. Training simulated the rounding used in the exported weights and taught the model to rank the first beat above the other beats of each bar.

The edge model trained on 2,312 tracks from Ballroom, JAAH, Hainsworth, GuitarSet, Groove MIDI, Filosax, RWC and Harmonix. It learned beat and downbeat times from the annotations and compared its predictions with the original detector on overlapping sections. A training-only output predicted the beat number within a bar. A separate set of 409 tracks informed selection of the 5,000-step checkpoint. Both models use the same file format. The extra weights take 1,403,140 bytes before compression.

### Original detector

The model learned from human annotations and from the answers of the Beat This! `final0` model on the same songs. The songs come as spectrograms from the [Beat This! dataset](https://zenodo.org/records/13922116), so no audio is involved. The [notices](../shared/src/commonMain/composeResources/files/licenses/beatweave/NOTICE.md) list the sources and licenses.

The training scripts are in [Downbeat](https://github.com/MetrolistGroup/Downbeat).

## Bar starts at song edges

For songs longer than a minute, Mix first analyzes 30-second windows near the start and end. Before fitting the grid, `MixBarModel` checks which detected beats start a bar. It leaves the beat times alone. Whole-song analysis uses BeatWeave's own bar tracker.

The classifier sees the current beat and up to eight neighbors on either side. Each beat contributes five values in this order.

1. The highest downbeat logit within three frames, clipped to ±8 and divided by four.
2. The beat logit clipped to 0 through 8 and divided by four.
3. Whether BeatWeave marked the beat as a downbeat.
4. The preceding beat interval divided by the median interval in the window, minus one and clipped to ±1.
5. The same value for the following interval.

Missing neighbors and intervals contribute zeros. One dense layer with 32 ReLU units and a linear output scores each beat. Positive scores mark bar starts. Mix keeps the original bars for windows with fewer than eight beats or when the F1 agreement between the two sets of bar starts falls below 90%. This limits how much a mistaken meter can change a transition.

Mix fetches the optional [bar classifier](https://github.com/MetrolistGroup/Downbeat/releases/tag/bars-v1) separately. If it is unavailable, the edge detector supplies the bar starts.

The file `bars.mbm` starts with ASCII `MBR1`, then 32 × 85 row-major weights, 32 biases, 32 output weights and one output bias, all little-endian float32. The output bias includes the decision threshold. Change the `+bars1` part of the edge detector ID when replacing this file. Existing cached analyses remain usable.

We froze the original beat model, `baseline.mbm`, and trained on human downbeat labels from the GuitarSet, Ballroom, JAAH and Hainsworth training splits of the same Beat This! collection. We used the original features, tempo changes of ±8% and pitch shifts of ±2 semitones. A detected beat within 70 ms of a labeled downbeat was a positive example. We added noise to the two scaled logits during training and selected the threshold on the validation splits. No user audio went into training.

## Replacing the model

Publish `beats.mbm`, `edges.mbm` and `vocals.mbm` together in every stable Downbeat release. These three models share one release URL, so include unchanged files too. Verify each download against `SHA256SUMS` before updating the URL in `DownbeatModel.kt`.

For each beat model that changed, update its file size, SHA-256 and model ID in `AutomixEngine.kt`. The ID is stored with every analysis. Songs that already have an analysis keep it, so change `SONG_ANALYSIS_KEY_SUFFIX` in `SongAnalysisEntity.kt` too if they should be analyzed again.

## File format

All numbers are little endian. The file starts with eight 32-bit integers: `0x4d424d31`, the three channel counts, the features per frame, the token width, the number of heads and the width of the hidden layer. The weights follow in the order of the layers above, and the number of transformer blocks comes right before the blocks. Each weight matrix has one float scale per row, then int8 values row by row, then one float bias per row where the layer has biases. The reader multiplies the scales in once when it loads the file.

Three layers are plain floats without a row scale or bias. The scale and then the shift for the 128 input bands come right after the header. Each transformer block starts with a gain for each number of the token before the attention, then another set before the dense layers. One more such set follows the last block. Inside a block the order is query, key, value, merge, expand and contract, and only the last two have biases.

## Vocal detection

Auto checks for competing voices near the start and end of a song. Mix downloads the 129 KB `vocals.mbm` file from [Downbeat v2](https://github.com/MetrolistGroup/Downbeat/releases/tag/v2) on first use and keeps it for offline analysis. The model reads the outer 30-second spectrograms that the beat detector already computed. Two convolutions extract frequency patterns. Eight temporal convolutions look across neighboring frames. Each output covers 100 ms.

Training used vocal estimates from [Open-Unmix HQ](https://zenodo.org/records/3370489) on 284 tracks. The model learned to predict the average vocal mask in the 200 Hz to 4 kHz range. Sustained instruments can also score highly. These scores describe likely vocal activity and do not identify singers.

The `vocals` column in `song_analysis` stores one byte per waveform sample. Values 1 through 255 encode scores between zero and one. A zero byte marks missing coverage. Auto adds a penalty of one second for each second where both scores reach 0.31. When comparing vocals, Auto skips a candidate if either song lacks a prediction at any sampled point in the fade. A timed fade can extend beyond the incoming song's vocal predictions even when the planned beats fit. If the vocal detector is unavailable, Mix saves the beats and key and Auto still uses loudness and phrase boundaries. Mix can add missing scores later from cached audio without rerunning beat detection. This also applies to analyses saved before the upgrade.
