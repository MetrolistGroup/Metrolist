package androidx.media3.decoder.opus;

import androidx.media3.common.util.UnstableApi;
import java.nio.ByteBuffer;
import java.util.List;

/**
 * Decodes mono and stereo Opus packets to PCM16 on the calling thread.
 *
 * <p>Going through the platform codec costs several process switches for every 20 ms packet, which
 * is most of its work. {@link LibopusAudioRenderer} avoids that for normal playback. This is for
 * callers that need a plain decoder: Mix playback and whole-file analysis.
 */
@UnstableApi
public final class OpusPcmDecoder implements AutoCloseable {

  public static final int SAMPLE_RATE = OpusDecoder.SAMPLE_RATE;

  /** The longest packet Opus allows: 120 ms. */
  public static final int MAX_PACKET_FRAMES = 960 * 6;

  /** The number of channels in the decoded PCM. */
  public final int channelCount;

  public final int preSkipFrames;
  private final int seekPreRollFrames;

  private long decoder;
  private int skipFrames;

  /**
   * @param initializationData The Opus identification header, optionally followed by the encoder
   *     delay and seek pre-roll.
   * @param downmix Whether to decode stereo as mono, which is cheaper than decoding both channels
   *     and mixing them.
   */
  public OpusPcmDecoder(List<byte[]> initializationData, boolean downmix)
      throws OpusDecoderException {
    if (!supports(initializationData)) {
      throw new OpusDecoderException("Unsupported Opus stream");
    }
    byte[] header = initializationData.get(0);
    channelCount = downmix ? 1 : OpusDecoder.getChannelCount(header);
    preSkipFrames = OpusDecoder.getPreSkipSamples(initializationData);
    seekPreRollFrames = OpusDecoder.getSeekPreRollSamples(initializationData);
    skipFrames = preSkipFrames;
    decoder = opusPcmOpen(channelCount, (short) ((header[16] & 0xFF) | (header[17] << 8)));
    if (decoder == 0) {
      throw new OpusDecoderException("Failed to initialize decoder");
    }
  }

  /** Returns whether the native library is available and the stream is plain mono or stereo. */
  public static boolean supports(List<byte[]> initializationData) {
    if (initializationData.isEmpty() || !OpusLibrary.isAvailable()) {
      return false;
    }
    byte[] header = initializationData.get(0);
    int channels = header.length >= 19 ? OpusDecoder.getChannelCount(header) : 0;
    return (channels == 1 || channels == 2) && header[18] == 0;
  }

  /**
   * Decodes one packet from {@code input}, and sets the position and limit of {@code output} around
   * its PCM. Both must be direct buffers. This drops the priming frames at the start of a stream and
   * the pre-roll after a seek, so the output can be empty.
   */
  public void decode(ByteBuffer input, int size, ByteBuffer output) throws OpusDecoderException {
    int frameSize = channelCount * 2;
    if (output.capacity() < MAX_PACKET_FRAMES * frameSize) {
      throw new IllegalArgumentException("Output buffer too small");
    }
    int frames = opusPcmDecode(decoder, input, size, output);
    if (frames < 0) {
      throw new OpusDecoderException("Decode error: " + frames, frames);
    }
    int dropped = Math.min(skipFrames, frames);
    skipFrames -= dropped;
    output.clear();
    output.limit(frames * frameSize);
    output.position(dropped * frameSize);
  }

  /**
   * Forgets the stream's state after a seek or a change of song.
   *
   * @param atStart Whether the next packet is the first of its stream. Any other packet needs the
   *     longer pre-roll before the output is correct.
   */
  public void reset(boolean atStart) {
    opusPcmReset(decoder);
    skipFrames = atStart ? preSkipFrames : seekPreRollFrames;
  }

  @Override
  public void close() {
    if (decoder != 0) {
      opusPcmClose(decoder);
      decoder = 0;
    }
  }

  private static native long opusPcmOpen(int channelCount, int gain);

  private static native int opusPcmDecode(
      long decoder, ByteBuffer input, int size, ByteBuffer output);

  private static native void opusPcmReset(long decoder);

  private static native void opusPcmClose(long decoder);
}
