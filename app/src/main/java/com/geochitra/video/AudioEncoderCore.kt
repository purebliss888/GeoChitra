package com.geochitra.video

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.SystemClock

/**
 * Captures microphone audio and encodes it to AAC on its own thread, writing the result
 * into a [MuxerSink] shared with the video encoder.
 *
 * Audio and video are only in sync if their timestamps come from the same clock. Camera
 * frame timestamps use either the monotonic clock or the boot-time clock depending on the
 * device, so [useBootTimeClock] must match whichever the camera uses (see
 * WatermarkedVideoRecorder) — otherwise audio would be offset by however long the device
 * has spent asleep.
 *
 * The caller must hold RECORD_AUDIO before constructing this; the constructor throws if
 * the microphone can't be opened, in which case recording should simply proceed without
 * audio.
 */
@SuppressLint("MissingPermission")
class AudioEncoderCore(private val useBootTimeClock: Boolean) {

    private companion object {
        const val SAMPLE_RATE = 44_100
        const val BIT_RATE = 96_000
        const val BYTES_PER_FRAME = 2 // 16-bit mono
        const val READ_CHUNK_BYTES = 4_096
        const val INPUT_TIMEOUT_US = 10_000L
        const val EOS_INPUT_TIMEOUT_US = 100_000L
        const val DRAIN_TIMEOUT_US = 10_000L
        const val MAX_EOS_DRAIN_ATTEMPTS = 200
        const val STOP_JOIN_TIMEOUT_MS = 3_000L
        const val NANOS_PER_SECOND = 1_000_000_000L
    }

    private val audioRecord: AudioRecord
    private val encoder: MediaCodec
    private val bufferInfo = MediaCodec.BufferInfo()

    private var sink: MuxerSink? = null
    private var thread: Thread? = null
    private var trackAdded = false

    @Volatile
    private var stopRequested = false

    init {
        val minBufferSize = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        check(minBufferSize > 0) { "Audio capture is not supported on this device" }

        val record = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBufferSize * 2, READ_CHUNK_BYTES * 4)
        )

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw IllegalStateException("Microphone could not be opened")
        }

        val format =
            MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 1).apply {
                setInteger(
                    MediaFormat.KEY_AAC_PROFILE,
                    MediaCodecInfo.CodecProfileLevel.AACObjectLC
                )
                setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, READ_CHUNK_BYTES)
            }

        val codec = try {
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also {
                it.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                it.start()
            }
        } catch (t: Throwable) {
            record.release()
            throw t
        }

        audioRecord = record
        encoder = codec
    }

    fun start(sink: MuxerSink) {
        this.sink = sink
        audioRecord.startRecording()
        thread = Thread({ runCaptureLoop() }, "AudioEncoderCore").also { it.start() }
    }

    /**
     * Stops capturing, flushes the encoder and waits for the capture thread to finish
     * (it releases its own resources and its share of the sink on the way out).
     */
    fun stop() {
        stopRequested = true
        try {
            thread?.join(STOP_JOIN_TIMEOUT_MS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    /** Releases everything without ever having started. */
    fun discard() {
        releaseResources()
    }

    private fun runCaptureLoop() {
        val sink = checkNotNull(sink)

        try {
            captureAndEncode(sink)
        } catch (t: Throwable) {
            // If the track never made it into the muxer, don't leave video waiting for it.
            if (!trackAdded) sink.abandonTrack()
        } finally {
            releaseResources()
            try {
                sink.release()
            } catch (_: Throwable) {
                // The video side reports finalization failures; nothing to add here.
            }
        }
    }

    private fun captureAndEncode(sink: MuxerSink) {
        val timestamp = AudioTimestamp()
        val timebase =
            if (useBootTimeClock) AudioTimestamp.TIMEBASE_BOOTTIME else AudioTimestamp.TIMEBASE_MONOTONIC

        var framesRead = 0L
        var anchorNs = Long.MIN_VALUE
        var lastPtsUs = Long.MIN_VALUE
        var lastDurationUs = 0L

        while (!stopRequested) {
            drainEncoder(sink, endOfStream = false)

            val inputIndex = encoder.dequeueInputBuffer(INPUT_TIMEOUT_US)
            if (inputIndex < 0) continue

            val input = encoder.getInputBuffer(inputIndex) ?: continue
            input.clear()

            val bytesRead = audioRecord.read(input, minOf(input.capacity(), READ_CHUNK_BYTES))
            if (bytesRead <= 0) {
                encoder.queueInputBuffer(inputIndex, 0, 0, maxOf(lastPtsUs, 0L), 0)
                if (bytesRead < 0) break
                continue
            }

            val frames = bytesRead / BYTES_PER_FRAME

            // Anchor the audio frame counter to the shared clock once the driver can tell
            // us how frame positions map to time; afterwards timestamps follow the audio
            // clock itself, which avoids per-buffer jitter.
            if (anchorNs == Long.MIN_VALUE &&
                audioRecord.getTimestamp(timestamp, timebase) == AudioRecord.SUCCESS
            ) {
                anchorNs = timestamp.nanoTime - framesToNanos(timestamp.framePosition)
            }

            val durationUs = framesToNanos(frames.toLong()) / 1_000
            var ptsUs =
                if (anchorNs != Long.MIN_VALUE) {
                    (anchorNs + framesToNanos(framesRead)) / 1_000
                } else {
                    // No driver timestamp yet: assume this buffer just finished being captured.
                    (now() - framesToNanos(frames.toLong())) / 1_000
                }

            if (lastPtsUs != Long.MIN_VALUE && ptsUs <= lastPtsUs) {
                ptsUs = lastPtsUs + lastDurationUs
            }

            framesRead += frames
            lastPtsUs = ptsUs
            lastDurationUs = durationUs

            encoder.queueInputBuffer(inputIndex, 0, bytesRead, ptsUs, 0)
        }

        val eosIndex = encoder.dequeueInputBuffer(EOS_INPUT_TIMEOUT_US)
        if (eosIndex >= 0) {
            val eosPtsUs = if (lastPtsUs == Long.MIN_VALUE) 0L else lastPtsUs + lastDurationUs
            encoder.queueInputBuffer(eosIndex, 0, 0, eosPtsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }

        drainEncoder(sink, endOfStream = true)
    }

    private fun drainEncoder(sink: MuxerSink, endOfStream: Boolean) {
        val timeoutUs = if (endOfStream) DRAIN_TIMEOUT_US else 0L
        var emptyAttempts = 0

        while (true) {
            val outputIndex = encoder.dequeueOutputBuffer(bufferInfo, timeoutUs)

            when {
                outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) return
                    emptyAttempts++
                    if (emptyAttempts >= MAX_EOS_DRAIN_ATTEMPTS) return
                }

                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    sink.addTrack(MuxerSink.Track.AUDIO, encoder.outputFormat)
                    trackAdded = true
                }

                outputIndex >= 0 -> {
                    val data = encoder.getOutputBuffer(outputIndex)

                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        // Already carried by the track format.
                        bufferInfo.size = 0
                    }

                    if (bufferInfo.size > 0 && data != null && trackAdded) {
                        data.position(bufferInfo.offset)
                        data.limit(bufferInfo.offset + bufferInfo.size)
                        sink.writeSample(MuxerSink.Track.AUDIO, data, bufferInfo)
                    }

                    encoder.releaseOutputBuffer(outputIndex, false)

                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return
                }
            }
        }
    }

    private fun releaseResources() {
        try {
            audioRecord.stop()
        } catch (_: Throwable) {
            // Not started, or already stopped.
        }
        audioRecord.release()

        try {
            encoder.stop()
        } catch (_: Throwable) {
            // Not started, or already stopped.
        }
        encoder.release()
    }

    private fun now(): Long =
        if (useBootTimeClock) SystemClock.elapsedRealtimeNanos() else System.nanoTime()

    private fun framesToNanos(frames: Long): Long = frames * NANOS_PER_SECOND / SAMPLE_RATE
}
