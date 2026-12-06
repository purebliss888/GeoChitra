package com.geochitra.video

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * A [MediaMuxer] shared between the video encoder (driven from the GL thread) and the
 * audio encoder (driven from its own thread).
 *
 * MediaMuxer can only be started once every track has been added, but each encoder only
 * learns its output format at its own pace — so this class:
 *  - starts the muxer as soon as all [expectedTracks] formats have arrived (or a track is
 *    abandoned because that encoder failed), and holds back any samples that arrive earlier;
 *  - drops audio that predates the first video frame, so the file doesn't begin with a
 *    stretch of sound over nothing (see [markVideoStart]);
 *  - finalizes the file only after every encoder has called [release], since each one
 *    finishes independently.
 *
 * All methods are safe to call from any thread.
 */
class MuxerSink(
    outputFile: File, private var expectedTracks: Int
) {

    enum class Track { VIDEO, AUDIO }

    private class PendingSample(
        val track: Track, val data: ByteBuffer, val info: MediaCodec.BufferInfo
    )

    private val muxer =
        MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val lock = Any()
    private val trackIndices = HashMap<Track, Int>()
    private val pending = ArrayList<PendingSample>()

    private var started = false
    private var finished = false

    // Every encoder that writes into this sink calls release() exactly once; the file is
    // finalized when the last of them does.
    private var remainingUsers = expectedTracks

    @Volatile
    private var videoStartUs = Long.MIN_VALUE

    /**
     * Records the presentation time of the first recorded video frame. Audio samples
     * stamped earlier than this are dropped. Must use the same clock as the audio
     * timestamps (see AudioEncoderCore).
     */
    fun markVideoStart(presentationTimeUs: Long) {
        videoStartUs = presentationTimeUs
    }

    fun addTrack(track: Track, format: MediaFormat) {
        synchronized(lock) {
            if (finished) return
            trackIndices[track] = muxer.addTrack(format)
            startIfReady()
        }
    }

    /**
     * Tells the sink a track will never arrive (e.g. the microphone failed to start), so
     * the muxer can start with the tracks it has instead of waiting forever. The caller
     * must still call [release] for its share.
     */
    fun abandonTrack() {
        synchronized(lock) {
            if (finished) return
            expectedTracks--
            startIfReady()
        }
    }

    fun writeSample(track: Track, data: ByteBuffer, info: MediaCodec.BufferInfo) {
        synchronized(lock) {
            if (finished) return

            if (started) {
                writeNow(track, data, info)
                return
            }

            // Muxer isn't running yet (still waiting on another track's format): keep a
            // private copy, since the codec reuses its output buffer once we return.
            val copy = ByteBuffer.allocate(info.size)
            copy.put(data)
            copy.flip()

            val infoCopy = MediaCodec.BufferInfo()
            infoCopy.set(0, info.size, info.presentationTimeUs, info.flags)

            pending.add(PendingSample(track, copy, infoCopy))
        }
    }

    /**
     * Called once by each encoder when it has finished. The file is finalized when the
     * last encoder releases. May throw if finalizing the file fails.
     */
    fun release() {
        synchronized(lock) {
            if (finished) return

            remainingUsers--
            if (remainingUsers > 0) return

            finished = true
            pending.clear()

            try {
                if (started) muxer.stop()
            } finally {
                muxer.release()
            }
        }
    }

    /** Tears the muxer down immediately, regardless of outstanding encoders. For failure paths. */
    fun forceRelease() {
        synchronized(lock) {
            if (finished) return

            finished = true
            pending.clear()

            try {
                if (started) muxer.stop()
            } catch (_: Throwable) {
                // Already failing; nothing useful to do with a second error.
            } finally {
                muxer.release()
            }
        }
    }

    private fun startIfReady() {
        if (started || expectedTracks <= 0 || trackIndices.size < expectedTracks) return

        muxer.start()
        started = true

        for (sample in pending) {
            writeNow(sample.track, sample.data, sample.info)
        }
        pending.clear()
    }

    private fun writeNow(track: Track, data: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (track == Track.AUDIO && info.presentationTimeUs < videoStartUs) return

        val index = trackIndices[track] ?: return
        muxer.writeSampleData(index, data, info)
    }
}
