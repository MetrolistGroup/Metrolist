# Audio processing

## Equalizer and gain

MetroEQ uses shared profiles and DSP under `shared`. Platform players apply those profiles through their PCM paths. Output volume carries attenuation and crossfade fades; do not apply crossfade gain before silence skipping or tempo processing.

MetroEQ band gains and AutoEQ imports support -30 to +30 dB. The separate output preamp supports -12 to +12 dB. Peak protection saturates isolated peaks before they drive the short-term envelope, reducing gain reduction for brief transients. A rolling pre-clip overload fraction spans waveform cycles: sustained periodic overload drives full limiter gain reduction while isolated transients do not, and the limiter releases gradually after the hold. Out-of-range float PCM is saturated per frame even with unity EQ, so buffer boundaries do not change nearby valid peaks. Identity EQ absorbs isolated overshoot continuously without changing in-range samples, while sustained overload and an existing release still apply limiter gain. Presets provide immediate profiles including Commute for transit clarity, Loudness, Pop, Electronic, Acoustic, Rock, Vocal, Treble boost and Bass boost. The graph shows the full band range plus preamp and holds its scale during a drag. Frequency edits stay within 20 Hz to 20 kHz, or the lower sample-rate ceiling, and stop at neighbouring bands. The editor lists bands by frequency while retaining their storage indices for reset and DSP history. Enabling MetroEQ retains the selected profile and live edits, or selects Flat when no profile is selected.

- Android uses Media3 audio processors and PCM16. Eligible compressed streams can offload when software effects, normalization boost, tempo, pitch and meter use do not require PCM. Normalization attenuation applies through output volume. Opus defers to `MediaCodecAudioRenderer` when the audio sink supports Opus offload, and uses in-process `LibopusAudioRenderer` for PCM decoding otherwise. Idle PCM16 equalizer and normalization processors pass input buffers through without copying. An output error or playback stall disables offload for the player lifetime and recovers on PCM.
- Desktop decodes through FFmpeg. `AudioRenderer` applies EQ and gain before silence skipping, then normalization and user volume at output. Linux sends PCM16 to a bounded PipeWire ring, with one stream per player; Windows, macOS and Linux fallback use Java Sound. Volume stays in software on every output, so normalization, mute and both crossfade gains follow the same PCM path. Gain changes reach PCM through a 10 ms ramp, so stepped volume and fade updates do not click. A Java Sound line buffers 300 ms because it has no native queue behind it, and DirectSound replays stale audio when a line runs dry. If an output closes, recovery opens a replacement, keeps the media-frame position and gain continuous, and replays retained unplayed PCM.
- iOS attaches `MTAudioProcessingTap` through `AVAudioMix` before starting a prepared player. Each tap owns its processing state. HLS fallback bypasses the tap, so MetroEQ, independent pitch and the meter are unavailable for that stream. Speed remains available.

PCM16 bypasses DSP when filters and gains are at unity and the limiter has finished releasing. Desktop returns the original PCM block and converts only the frames a visible meter still needs. Float PCM retains peak protection at unity because native backends can supply samples outside full scale. Re-enabling a skipped band clears its stale filter history.

Android's System equalizer opens the installed audio-effects panel for the current audio session. The primary player, preloads and ordinary stream replacements share one session ID, so system effects stay attached across track changes and crossfades. Xiaomi devices retain a separate session for a next track prepared in its own player, as for crossfades and videos. HyperOS can stall a shared session after a muted track idles on it for about a minute in the background. On Xiaomi, the preload's ID becomes the current session when it is promoted, so that handoff sends one open and one close notification and may require reopening the system equalizer. Gapless playlist transitions keep the same session on all devices. The session stays open until its last attached player releases. Bluetooth stuck-output recovery prepares a fresh ID and adopts it after a successful handoff, with one close and one open notification. A failed replacement leaves the current session unchanged. MetroEQ and normalization still process PCM separately for each player. Panel availability depends on the device and route. Changing hardware audio processing requires restart because the sink reads it at construction.

A PCM preload on an offloaded session can move its effect chain away from the playing track. When offload is requested or the current AudioTrack is still offloaded, Android skips separate-player next-track preloads that would share that session. The queue prepares the next track when playback advances instead. An existing shared-session secondary player keeps the primary on PCM until that secondary player releases. Gapless playlist preloads and Xiaomi's separate-session preloads remain available.

## Tempo and pitch

Keep speed and pitch independent. Android uses the software path when pitch requires it. Desktop uses `AudioTempoProcessor`; iOS uses AVPlayer's spectral algorithm for speed and a tap-owned NewTimePitch unit for independent pitch.

Pitch changes must reach both players during a crossfade. HLS cannot apply pitch-changing presets. Device Connect sends pitch only to peers advertising support; see [compatibility](device-connect.md#compatibility-and-queues).

## Silence and recovery

Android and desktop detect sustained silence before compressing it. Preserve the removed-frame accounting in playback clocks. Android instant silence skipping uses a separate detector and seek path; disabling it must stop detection work without changing ordinary PCM output.

Recovery budgets span replacement players. Preparing a candidate does not reset the budget. Preserve the current position and playback intent, and keep a warm candidate muted until promotion. Intentional crossfades retain their overlap and gain ramps.

Android Bluetooth recovery observes the actual AudioTrack route and available output signals. Pauses, buffering, muted output and transitions defer recovery. Do not infer audible failure from source silence or missing Bluetooth permission. Validate route recovery on real hardware.

## Meter

The shared 18-band meter captures PCM only while the MetroEQ page is visible. Analysis runs outside the audio callback. Hiding the page or its window stops capture and analysis and clears display state. While paused, levels decay to zero and the update loop stops. Playback and visibility changes restart updates immediately. Preserve stereo energy when combining channels.

## Verification

Run affected [platform checks](checks.md#platform-checks). Check audible output on each affected route with effects on and off, speed/pitch changes, silence skipping, crossfade and interruption. iOS HLS needs a separate check for its unavailable-processing state. Backend tests cannot verify offload, Bluetooth output or tap installation on devices.

On a Pixel, enable a noticeable system equalizer preset and change tracks manually and at EOF, with crossfade on and off and with video playback enabled. The effect should remain active without reopening its panel. While an offload-compatible track plays, queue a video and confirm the effect stays active before the boundary and the video starts when playback advances. With a PCM video preload ready, disable software effects and confirm the primary stays on PCM until the preload releases. On Xiaomi with HyperOS, leave a crossfade or video preload waiting in the background for more than a minute and confirm the current track keeps playing. Cancel a silent preload on either device and confirm the current effects session stays open.
