package com.geochitra.video

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.view.Surface

/**
 * Wraps a Surface-mode H.264 [MediaCodec] video encoder, writing its output into the
 * shared [MuxerSink]. Frames are supplied by drawing (via GL) into [inputSurface] rather
 * than by pushing raw buffers — this lets the encoder's hardware handle RGB-to-YUV
 * conversion instead of doing it manually, which is both faster and far more portable
 * across devices than hand-rolled buffer-mode YUV packing.
 *
 * [width]/[height] should already be the correctly-oriented output dimensions (i.e. the
 * caller — see WatermarkedVideoRecorder — is responsible for swapping them for a
 * portrait recording) and pixels drawn into [inputSurface] should already be
 * correctly rotated. No container-level rotation hint is applied: confirmed via device
 * testing that the camera texture's own transform (uTexMatrix, tracking
 * Preview.targetRotation) already orients pixels correctly, the same mechanism the live
 * preview relies on — an additional orientation hint here would double-rotate the output,
 * exactly the class of bug the preview had before that was fixed.
 *
 * Audio, if any, is handled separately by [AudioEncoderCore] into the same sink.
 */
class VideoEncoderCore(
    private val sink: MuxerSink,
    width: Int,
    height: Int,
    bitRate: Int = width * height * 6,
    frameRate: Int = 30
) {

    private companion object {
        const val EOS_DRAIN_TIMEOUT_US = 10_000L
    }

    val inputSurface: Surface

    private val encoder: MediaCodec
    private val bufferInfo = MediaCodec.BufferInfo()

    private var trackAdded = false

    init {
        val format =
            MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                )
                setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

        encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        inputSurface = encoder.createInputSurface()
        encoder.start()
    }

    /**
     * Pulls any encoded output currently available and writes it to the sink. Pass
     * [endOfStream] = true after the last frame has been drawn, to signal end-of-stream
     * and block until every remaining buffer has been drained.
     *
     * For steady-state per-frame calls ([endOfStream] = false) this never blocks — a
     * nonzero dequeue timeout here was previously stealing up to ~10ms from every single
     * recorded frame's budget, which was the dominant cause of the render loop falling
     * behind the camera's frame rate. Only the end-of-stream drain (a one-time cost when
     * recording stops) waits for buffers to actually become available.
     */
    fun drainEncoder(endOfStream: Boolean) {
        if (endOfStream) {
            encoder.signalEndOfInputStream()
        }

        val timeoutUs = if (endOfStream) EOS_DRAIN_TIMEOUT_US else 0L

        while (true) {
            val outputBufferIndex = encoder.dequeueOutputBuffer(bufferInfo, timeoutUs)

            when {
                outputBufferIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) return
                    // else: keep looping until end-of-stream is actually reached below
                }

                outputBufferIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    check(!trackAdded) { "Encoder output format changed twice" }
                    sink.addTrack(MuxerSink.Track.VIDEO, encoder.outputFormat)
                    trackAdded = true
                }

                outputBufferIndex >= 0 -> {
                    val encodedData = encoder.getOutputBuffer(outputBufferIndex)

                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        // Codec-specific config data is already captured via addTrack(); skip it here.
                        bufferInfo.size = 0
                    }

                    if (bufferInfo.size != 0 && encodedData != null) {
                        check(trackAdded) { "Track not added before receiving encoded data" }
                        encodedData.position(bufferInfo.offset)
                        encodedData.limit(bufferInfo.offset + bufferInfo.size)
                        sink.writeSample(MuxerSink.Track.VIDEO, encodedData, bufferInfo)
                    }

                    encoder.releaseOutputBuffer(outputBufferIndex, false)

                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        return
                    }
                }
            }
        }
    }

    /**
     * Releases the codec and this encoder's share of the sink. The file itself is
     * finalized once the audio encoder (if any) has also finished. May throw if
     * finalizing the file fails.
     */
    fun release() {
        try {
            encoder.stop()
        } finally {
            encoder.release()
            inputSurface.release()
            sink.release()
        }
    }
}
