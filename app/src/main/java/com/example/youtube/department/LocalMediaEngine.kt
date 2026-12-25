package com.example.youtube.department

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer

data class LocalMediaMetadata(
    val fileName: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val bitrateBps: Int,
    val rotationDeg: Int,
    val mimeType: String,
    val hasVideo: Boolean,
    val hasAudio: Boolean,
    val backend: String = "LOCAL_ANDROID_MEDIA_API"
)

data class LocalMediaTransformResult(
    val success: Boolean,
    val outputPath: String,
    val outputSizeBytes: Long,
    val message: String,
    val backend: String = "LOCAL_ANDROID_MEDIA_API"
)

/**
 * REAL on-device media processing engine powered by native Android APIs
 * (`MediaMetadataRetriever`, `MediaExtractor`, `MediaMuxer`) — works on Android 15
 * (Realme 11 5G, ARM64) without requiring an external Termux or FFmpeg binary.
 *
 * Honest scope boundary:
 * - Supports local metadata inspection, lossless MP4 trim/remux, and audio-track extraction.
 * - Full codec transcoding, video filters, overlays, and subtitle burn-in still require
 *   native `ffmpeg` (optional Termux or GitHub Actions cloud worker).
 */
class LocalMediaEngine {

    suspend fun inspectMedia(file: File): Result<LocalMediaMetadata> = withContext(Dispatchers.IO) {
        runCatching {
            require(file.exists() && file.isFile) { "Media file not found: ${file.name}" }
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                val bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0
                val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                val mime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE).orEmpty()
                val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
                val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
                LocalMediaMetadata(
                    fileName = file.name,
                    sizeBytes = file.length(),
                    durationMs = duration,
                    width = width,
                    height = height,
                    bitrateBps = bitrate,
                    rotationDeg = rotation,
                    mimeType = mime,
                    hasVideo = hasVideo,
                    hasAudio = hasAudio
                )
            } finally {
                runCatching { retriever.release() }
            }
        }
    }

    /**
     * Lossless MP4 trim / remux via Android `MediaExtractor` + `MediaMuxer`.
     */
    suspend fun trimOrRemuxMp4(
        inputFile: File,
        outputFile: File,
        startMs: Long = 0L,
        endMs: Long = -1L
    ): LocalMediaTransformResult = withContext(Dispatchers.IO) {
        remuxInternal(inputFile, outputFile, startMs, endMs, audioOnly = false)
    }

    /**
     * Extracts the audio track from an MP4/video container into an `.m4a` file locally.
     */
    suspend fun extractAudioTrack(
        inputFile: File,
        outputM4aFile: File
    ): LocalMediaTransformResult = withContext(Dispatchers.IO) {
        remuxInternal(inputFile, outputM4aFile, startMs = 0L, endMs = -1L, audioOnly = true)
    }

    private fun remuxInternal(
        inputFile: File,
        outputFile: File,
        startMs: Long,
        endMs: Long,
        audioOnly: Boolean
    ): LocalMediaTransformResult {
        if (!inputFile.exists() || !inputFile.isFile) {
            return LocalMediaTransformResult(false, "", 0L, "Input file not found: ${inputFile.name}")
        }
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            extractor.setDataSource(inputFile.absolutePath)
            val trackMap = mutableMapOf<Int, Int>()
            outputFile.parentFile?.mkdirs()
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                val include = if (audioOnly) {
                    mime.startsWith("audio/")
                } else {
                    mime.startsWith("video/") || mime.startsWith("audio/")
                }
                if (include) {
                    extractor.selectTrack(i)
                    trackMap[i] = muxer.addTrack(fmt)
                }
            }
            if (trackMap.isEmpty()) {
                return LocalMediaTransformResult(
                    false, "", 0L,
                    if (audioOnly) "No audio track found in ${inputFile.name}." else "No compatible video/audio tracks found."
                )
            }
            muxer.start()

            val startUs = (startMs.coerceAtLeast(0L)) * 1000L
            val endUs = if (endMs > startMs) endMs * 1000L else Long.MAX_VALUE
            if (startUs > 0L) extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

            val buffer = ByteBuffer.allocate(1024 * 1024)
            val info = MediaCodec.BufferInfo()
            var writtenSamples = 0

            while (true) {
                info.offset = 0
                info.size = extractor.readSampleData(buffer, 0)
                if (info.size < 0) break
                val sampleTime = extractor.sampleTime
                if (sampleTime > endUs) break
                val srcTrack = extractor.sampleTrackIndex
                val dstTrack = trackMap[srcTrack]
                if (dstTrack != null) {
                    info.presentationTimeUs = sampleTime
                    info.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_SYNC_FRAME
                    } else 0
                    muxer.writeSampleData(dstTrack, buffer, info)
                    writtenSamples++
                }
                extractor.advance()
            }
            muxer.stop()
            LocalMediaTransformResult(
                success = outputFile.exists() && outputFile.length() > 0L,
                outputPath = outputFile.absolutePath,
                outputSizeBytes = outputFile.length(),
                message = "Processed $writtenSamples samples via Android MediaMuxer (${outputFile.name})."
            )
        } catch (err: Exception) {
            runCatching { outputFile.delete() }
            LocalMediaTransformResult(false, "", 0L, "MediaMuxer error: ${err.message ?: err.javaClass.simpleName}")
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }
}
