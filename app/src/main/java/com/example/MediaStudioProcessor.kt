package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer

object MediaStudioProcessor {
    private const val TAG = "MediaStudioProcessor"

    private fun selectTrack(extractor: MediaExtractor, mimePrefix: String): Int {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
            if (mime.startsWith(mimePrefix)) {
                return i
            }
        }
        return -1
    }

    suspend fun trimAudio(
        context: Context,
        srcUri: Uri,
        destFile: File,
        startMs: Long,
        endMs: Long,
        onProgress: (Float) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        val tempWav = File(context.cacheDir, "temp_trim.wav")
        try {
            onProgress(0.1f)
            val audioInfo = decodeUriToPcm(context, srcUri, tempWav) ?: return@withContext false
            onProgress(0.5f)

            val bytesPerSec = audioInfo.sampleRate * audioInfo.channels * 2
            val startOff = (startMs / 1000f * bytesPerSec).toLong()
            var endOff = (endMs / 1000f * bytesPerSec).toLong()

            val tempLen = tempWav.length() - 44
            if (endOff > tempLen) endOff = tempLen
            if (startOff >= endOff) {
                tempWav.delete()
                return@withContext false
            }

            val fis = FileInputStream(tempWav)
            fis.skip(44 + startOff)

            val fos = FileOutputStream(destFile)
            val placeholder = ByteArray(44)
            fos.write(placeholder)

            var remaining = endOff - startOff
            val buffer = ByteArray(4096)
            var totalWritten = 0L

            while (remaining > 0) {
                val readAmount = if (remaining > buffer.size) buffer.size else remaining.toInt()
                val read = fis.read(buffer, 0, readAmount)
                if (read <= 0) break
                fos.write(buffer, 0, read)
                totalWritten += read
                remaining -= read
                onProgress(0.5f + (totalWritten.toFloat() / (endOff - startOff)) * 0.49f)
            }

            fis.close()
            fos.close()

            val randomAccessFile = RandomAccessFile(destFile, "rw")
            randomAccessFile.seek(0)
            val wavHeader = getWavHeader(totalWritten, audioInfo.sampleRate, audioInfo.channels)
            randomAccessFile.write(wavHeader)
            randomAccessFile.close()

            onProgress(1.0f)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error in trimAudio", e)
            false
        } finally {
            tempWav.delete()
        }
    }

    suspend fun mergeAudio(
        context: Context,
        srcUris: List<Uri>,
        destFile: File,
        onProgress: (Float) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        if (srcUris.isEmpty()) return@withContext false
        val tempFiles = mutableListOf<File>()
        try {
            var firstInfo: AudioInfo? = null
            for ((index, uri) in srcUris.withIndex()) {
                val tempWav = File(context.cacheDir, "temp_merge_$index.wav")
                tempFiles.add(tempWav)
                val info = decodeUriToPcm(context, uri, tempWav)
                if (firstInfo == null) firstInfo = info
                onProgress((index + 1).toFloat() / srcUris.size * 0.4f)
            }

            if (firstInfo == null) return@withContext false

            val fos = FileOutputStream(destFile)
            val placeholder = ByteArray(44)
            fos.write(placeholder)

            var totalWritten = 0L
            val buffer = ByteArray(4096)

            for ((index, tempWav) in tempFiles.withIndex()) {
                if (!tempWav.exists()) continue
                val fis = FileInputStream(tempWav)
                fis.skip(44)
                while (true) {
                    val read = fis.read(buffer)
                    if (read <= 0) break
                    fos.write(buffer, 0, read)
                    totalWritten += read
                }
                fis.close()
                onProgress(0.4f + ((index + 1).toFloat() / tempFiles.size) * 0.5f)
            }
            fos.close()

            val randomAccessFile = RandomAccessFile(destFile, "rw")
            randomAccessFile.seek(0)
            val wavHeader = getWavHeader(totalWritten, firstInfo.sampleRate, firstInfo.channels)
            randomAccessFile.write(wavHeader)
            randomAccessFile.close()

            onProgress(1.0f)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error in mergeAudio", e)
            false
        } finally {
            tempFiles.forEach { it.delete() }
        }
    }

    suspend fun convertToWav(
        context: Context,
        srcUri: Uri,
        destFile: File,
        onProgress: (Float) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        var extractor: MediaExtractor? = null
        var codec: MediaCodec? = null
        var fos: FileOutputStream? = null
        try {
            extractor = MediaExtractor()
            val pfd = context.contentResolver.openFileDescriptor(srcUri, "r") ?: return@withContext false
            extractor.setDataSource(pfd.fileDescriptor)
            pfd.close()

            val trackIndex = selectTrack(extractor, "audio/")
            if (trackIndex < 0) return@withContext false
            extractor.selectTrack(trackIndex)

            val format = extractor.getTrackFormat(trackIndex)
            val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 1L

            val mime = format.getString(MediaFormat.KEY_MIME) ?: return@withContext false
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            fos = FileOutputStream(destFile)
            val placeholderHeader = ByteArray(44)
            fos.write(placeholderHeader)

            var totalPcmBytes = 0L
            val bufferInfo = MediaCodec.BufferInfo()
            var isExtractorDone = false
            var isDecoderDone = false

            while (!isDecoderDone) {
                if (!isExtractorDone) {
                    val inputBufferIndex = codec.dequeueInputBuffer(10000)
                    if (inputBufferIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputBufferIndex)!!
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inputBufferIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            isExtractorDone = true
                        } else {
                            val presentationTimeUs = extractor.sampleTime
                            codec.queueInputBuffer(inputBufferIndex, 0, sampleSize, presentationTimeUs, 0)
                            extractor.advance()
                        }
                    }
                }

                val outputBufferIndex = codec.dequeueOutputBuffer(bufferInfo, 10000)
                if (outputBufferIndex >= 0) {
                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        isDecoderDone = true
                    }
                    if (bufferInfo.size > 0) {
                        val outputBuffer = codec.getOutputBuffer(outputBufferIndex)!!
                        outputBuffer.position(bufferInfo.offset)
                        outputBuffer.limit(bufferInfo.offset + bufferInfo.size)

                        val chunk = ByteArray(bufferInfo.size)
                        outputBuffer.get(chunk)
                        fos.write(chunk)
                        totalPcmBytes += bufferInfo.size

                        onProgress((bufferInfo.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f))
                    }
                    codec.releaseOutputBuffer(outputBufferIndex, false)
                }
            }

            fos.close()
            fos = null

            val randomAccessFile = RandomAccessFile(destFile, "rw")
            randomAccessFile.seek(0)
            val wavHeader = getWavHeader(totalPcmBytes, sampleRate, channelCount)
            randomAccessFile.write(wavHeader)
            randomAccessFile.close()

            true
        } catch (e: Exception) {
            Log.e(TAG, "Error converting to WAV", e)
            false
        } finally {
            extractor?.release()
            try { codec?.stop(); codec?.release() } catch (ignored: Exception) {}
            fos?.close()
        }
    }

    suspend fun wavToM4a(
        wavFile: File,
        destM4aFile: File,
        defaultSampleRate: Int = 44100,
        defaultChannels: Int = 2,
        onProgress: (Float) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        var fis: FileInputStream? = null
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        try {
            fis = FileInputStream(wavFile)
            val header = ByteArray(44)
            val readLen = fis.read(header)
            
            var sampleRate = defaultSampleRate
            var channels = defaultChannels
            
            if (readLen == 44 && header[0] == 'R'.code.toByte()) {
                channels = (header[22].toInt() and 0xFF) or ((header[23].toInt() and 0xFF) shl 8)
                sampleRate = (header[24].toInt() and 0xFF) or ((header[25].toInt() and 0xFF) shl 8) or ((header[26].toInt() and 0xFF) shl 16) or ((header[27].toInt() and 0xFF) shl 24)
            }

            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels)
            format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            format.setInteger(MediaFormat.KEY_BIT_RATE, 128000)
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1024 * 64)

            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            muxer = MediaMuxer(destM4aFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var audioTrackIndex = -1

            val bufferInfo = MediaCodec.BufferInfo()
            val fileLength = (wavFile.length() - 44).coerceAtLeast(0)
            var totalBytesRead = 0L

            var isFisDone = false
            var isEncoderDone = false

            while (!isEncoderDone) {
                if (!isFisDone) {
                    val inputBufferIndex = codec.dequeueInputBuffer(10000)
                    if (inputBufferIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputBufferIndex)!!
                        inputBuffer.clear()
                        val capacity = inputBuffer.remaining()
                        val data = ByteArray(capacity)
                        val read = fis.read(data)
                        if (read < 0) {
                            codec.queueInputBuffer(inputBufferIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            isFisDone = true
                        } else {
                            inputBuffer.put(data, 0, read)
                            totalBytesRead += read
                            val presentationTimeUs = (totalBytesRead.toDouble() / (sampleRate * channels * 2) * 1000000).toLong()
                            codec.queueInputBuffer(inputBufferIndex, 0, read, presentationTimeUs, 0)

                            if (fileLength > 0) {
                                onProgress((totalBytesRead.toFloat() / fileLength).coerceIn(0f, 1f))
                            }
                        }
                    }
                }

                val outputBufferIndex = codec.dequeueOutputBuffer(bufferInfo, 10000)
                if (outputBufferIndex >= 0) {
                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        isEncoderDone = true
                    }
                    if (bufferInfo.size > 0 && audioTrackIndex >= 0) {
                        val outputBuffer = codec.getOutputBuffer(outputBufferIndex)!!
                        muxer.writeSampleData(audioTrackIndex, outputBuffer, bufferInfo)
                    }
                    codec.releaseOutputBuffer(outputBufferIndex, false)
                } else if (outputBufferIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val newFormat = codec.outputFormat
                    audioTrackIndex = muxer.addTrack(newFormat)
                    muxer.start()
                }
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error encoding WAV to M4A", e)
            false
        } finally {
            try { codec?.stop(); codec?.release() } catch (ignored: Exception) {}
            try { muxer?.stop(); muxer?.release() } catch (ignored: Exception) {}
            fis?.close()
        }
    }

    suspend fun extractAudioFromVideo(
        context: Context,
        srcVideoUri: Uri,
        destM4aFile: File,
        onProgress: (Float) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        var extractor: MediaExtractor? = null
        var muxer: MediaMuxer? = null
        try {
            extractor = MediaExtractor()
            val pfd = context.contentResolver.openFileDescriptor(srcVideoUri, "r") ?: return@withContext false
            extractor.setDataSource(pfd.fileDescriptor)
            pfd.close()

            val audioTrackIndex = selectTrack(extractor, "audio/")
            if (audioTrackIndex < 0) return@withContext false
            extractor.selectTrack(audioTrackIndex)

            val format = extractor.getTrackFormat(audioTrackIndex)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 1L

            muxer = MediaMuxer(destM4aFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outTrackIndex = muxer.addTrack(format)
            muxer.start()

            val bufferSize = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 1024 * 256
            val buffer = ByteBuffer.allocateDirect(bufferSize)
            val bufferInfo = MediaCodec.BufferInfo()

            while (true) {
                bufferInfo.offset = 0
                bufferInfo.size = extractor.readSampleData(buffer, 0)
                if (bufferInfo.size < 0) break

                bufferInfo.presentationTimeUs = extractor.sampleTime
                bufferInfo.flags = extractor.sampleFlags

                muxer.writeSampleData(outTrackIndex, buffer, bufferInfo)

                if (durationUs > 0) {
                    onProgress((extractor.sampleTime.toFloat() / durationUs).coerceIn(0f, 1f))
                }
                extractor.advance()
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error extracting audio from video", e)
            false
        } finally {
            extractor?.release()
            try { muxer?.stop(); muxer?.release() } catch (ignored: Exception) {}
        }
    }

    suspend fun loopAudio(
        context: Context,
        srcUri: Uri,
        destM4aFile: File,
        loopsCount: Int,
        onProgress: (Float) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        val tempWav = File(context.cacheDir, "temp_loop.wav")
        try {
            onProgress(0.1f)
            val info = decodeUriToPcm(context, srcUri, tempWav) ?: return@withContext false
            onProgress(0.3f)

            val fos = FileOutputStream(destM4aFile)
            val placeholder = ByteArray(44)
            fos.write(placeholder)

            var totalWritten = 0L
            val buffer = ByteArray(4096)

            for (i in 0 until loopsCount) {
                val fis = FileInputStream(tempWav)
                fis.skip(44) // Skip header
                while (true) {
                    val read = fis.read(buffer)
                    if (read <= 0) break
                    fos.write(buffer, 0, read)
                    totalWritten += read
                }
                fis.close()
                onProgress(0.3f + ((i + 1).toFloat() / loopsCount) * 0.65f)
            }
            fos.close()

            val randomAccessFile = RandomAccessFile(destM4aFile, "rw")
            randomAccessFile.seek(0)
            val wavHeader = getWavHeader(totalWritten, info.sampleRate, info.channels)
            randomAccessFile.write(wavHeader)
            randomAccessFile.close()

            onProgress(1.0f)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error looping audio", e)
            false
        } finally {
            tempWav.delete()
        }
    }

    suspend fun combineVideoAndAudio(
        context: Context,
        srcVideoUri: Uri,
        srcAudioUri: Uri,
        destVideoFile: File,
        onProgress: (Float) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        var videoExtractor: MediaExtractor? = null
        var audioExtractor: MediaExtractor? = null
        var muxer: MediaMuxer? = null
        val tempWav = File(context.cacheDir, "temp_solder.wav")
        val tempM4a = File(context.cacheDir, "temp_solder.m4a")
        try {
            onProgress(0.1f)
            convertToWav(context, srcAudioUri, tempWav) { }
            onProgress(0.3f)
            val formatWav = MediaExtractor()
            var sRate = 44100
            var chans = 2
            try {
                formatWav.setDataSource(tempWav.absolutePath)
                val tIdx = selectTrack(formatWav, "audio/")
                if (tIdx >= 0) {
                    val fmt = formatWav.getTrackFormat(tIdx)
                    if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) chans = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
            } catch(e:Exception){} finally { formatWav.release() }
            
            wavToM4a(tempWav, tempM4a, sRate, chans) { }
            onProgress(0.5f)

            videoExtractor = MediaExtractor()
            var pfd = context.contentResolver.openFileDescriptor(srcVideoUri, "r") ?: return@withContext false
            videoExtractor.setDataSource(pfd.fileDescriptor)
            pfd.close()

            audioExtractor = MediaExtractor()
            audioExtractor.setDataSource(tempM4a.absolutePath)

            val videoTrackIdx = selectTrack(videoExtractor, "video/")
            val audioTrackIdx = selectTrack(audioExtractor, "audio/")

            if (videoTrackIdx < 0 || audioTrackIdx < 0) return@withContext false

            videoExtractor.selectTrack(videoTrackIdx)
            audioExtractor.selectTrack(audioTrackIdx)

            val videoFormat = videoExtractor.getTrackFormat(videoTrackIdx)
            val audioFormat = audioExtractor.getTrackFormat(audioTrackIdx)

            muxer = MediaMuxer(destVideoFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outVideoTrackIdx = muxer.addTrack(videoFormat)
            val outAudioTrackIdx = muxer.addTrack(audioFormat)
            muxer.start()

            val vBuffer = ByteBuffer.allocateDirect(1024 * 1024)
            val vBufferInfo = MediaCodec.BufferInfo()

            while (true) {
                vBufferInfo.offset = 0
                vBufferInfo.size = videoExtractor.readSampleData(vBuffer, 0)
                if (vBufferInfo.size < 0) break

                vBufferInfo.presentationTimeUs = videoExtractor.sampleTime
                vBufferInfo.flags = videoExtractor.sampleFlags

                muxer.writeSampleData(outVideoTrackIdx, vBuffer, vBufferInfo)
                videoExtractor.advance()
            }

            val aBuffer = ByteBuffer.allocateDirect(1024 * 256)
            val aBufferInfo = MediaCodec.BufferInfo()

            while (true) {
                aBufferInfo.offset = 0
                aBufferInfo.size = audioExtractor.readSampleData(aBuffer, 0)
                if (aBufferInfo.size < 0) break

                aBufferInfo.presentationTimeUs = audioExtractor.sampleTime
                aBufferInfo.flags = audioExtractor.sampleFlags

                muxer.writeSampleData(outAudioTrackIdx, aBuffer, aBufferInfo)
                audioExtractor.advance()
            }

            onProgress(1.0f)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error combining video and audio", e)
            false
        } finally {
            videoExtractor?.release()
            audioExtractor?.release()
            tempWav.delete()
            tempM4a.delete()
            try { muxer?.stop(); muxer?.release() } catch (ignored: Exception) {}
        }
    }

    private suspend fun decodeUriToPcm(context: Context, uri: Uri, destFile: File): AudioInfo? = withContext(Dispatchers.IO) {
        var extractor: MediaExtractor? = null
        var codec: MediaCodec? = null
        var fos: FileOutputStream? = null
        try {
            extractor = MediaExtractor()
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return@withContext null
            extractor.setDataSource(pfd.fileDescriptor)
            pfd.close()

            val trackIndex = selectTrack(extractor, "audio/")
            if (trackIndex < 0) return@withContext null
            extractor.selectTrack(trackIndex)

            val format = extractor.getTrackFormat(trackIndex)
            val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            val mime = format.getString(MediaFormat.KEY_MIME) ?: return@withContext null
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            fos = FileOutputStream(destFile)
            val bufferInfo = MediaCodec.BufferInfo()
            var isExtractorDone = false
            var isDecoderDone = false

            while (!isDecoderDone) {
                if (!isExtractorDone) {
                    val inputBufferIndex = codec.dequeueInputBuffer(10000)
                    if (inputBufferIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputBufferIndex)!!
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inputBufferIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            isExtractorDone = true
                        } else {
                            codec.queueInputBuffer(inputBufferIndex, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outputBufferIndex = codec.dequeueOutputBuffer(bufferInfo, 10000)
                if (outputBufferIndex >= 0) {
                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        isDecoderDone = true
                    }
                    if (bufferInfo.size > 0) {
                        val outputBuffer = codec.getOutputBuffer(outputBufferIndex)!!
                        outputBuffer.position(bufferInfo.offset)
                        outputBuffer.limit(bufferInfo.offset + bufferInfo.size)

                        val chunk = ByteArray(bufferInfo.size)
                        outputBuffer.get(chunk)
                        fos.write(chunk)
                    }
                    codec.releaseOutputBuffer(outputBufferIndex, false)
                }
            }
            AudioInfo(sampleRate, channelCount, destFile.length())
        } catch (e: Exception) {
            Log.e(TAG, "Error in decodeUriToPcm", e)
            null
        } finally {
            extractor?.release()
            try { codec?.stop(); codec?.release() } catch (ignored: Exception) {}
            fos?.close()
        }
    }

    suspend fun mixAudioFiles(
        context: Context,
        voiceUri: Uri,
        musicUri: Uri,
        destWavFile: File,
        voiceVolume: Float,
        musicVolume: Float,
        onProgress: (Float) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        val tempVoicePcm = File(context.cacheDir, "temp_voice.pcm")
        val tempMusicPcm = File(context.cacheDir, "temp_music.pcm")
        try {
            onProgress(0.1f)
            val voiceInfo = decodeUriToPcm(context, voiceUri, tempVoicePcm) ?: return@withContext false
            onProgress(0.4f)
            val musicInfo = decodeUriToPcm(context, musicUri, tempMusicPcm) ?: return@withContext false
            onProgress(0.6f)

            val targetSampleRate = voiceInfo.sampleRate
            val vChannels = voiceInfo.channels
            val mChannels = musicInfo.channels
            val outChannels = 2 // Output stereo representation internally but written as 2 channel header

            val voiceStream = DataInputStream(BufferedInputStream(FileInputStream(tempVoicePcm)))
            val musicStream = DataInputStream(BufferedInputStream(FileInputStream(tempMusicPcm)))
            val outputStream = DataOutputStream(BufferedOutputStream(FileOutputStream(destWavFile)))

            val placeholder = ByteArray(44)
            outputStream.write(placeholder)

            var totalPcmBytes = 0L
            var vAvailable = true
            var mAvailable = true

            while (vAvailable || mAvailable) {
                var vL = 0f
                var vR = 0f
                if (vAvailable) {
                    try {
                        if (vChannels == 1) {
                            val smp = java.lang.Short.reverseBytes(voiceStream.readShort()).toFloat()
                            vL = smp; vR = smp
                        } else {
                            vL = java.lang.Short.reverseBytes(voiceStream.readShort()).toFloat()
                            vR = java.lang.Short.reverseBytes(voiceStream.readShort()).toFloat()
                        }
                    } catch (e: java.io.EOFException) {
                        vAvailable = false
                    }
                }

                var mL = 0f
                var mR = 0f
                if (mAvailable) {
                    try {
                        if (mChannels == 1) {
                            val smp = java.lang.Short.reverseBytes(musicStream.readShort()).toFloat()
                            mL = smp; mR = smp
                        } else {
                            mL = java.lang.Short.reverseBytes(musicStream.readShort()).toFloat()
                            mR = java.lang.Short.reverseBytes(musicStream.readShort()).toFloat()
                        }
                    } catch (e: java.io.EOFException) {
                        mAvailable = false
                    }
                }

                if (!vAvailable && !mAvailable) break

                val mixL = (vL * voiceVolume + mL * musicVolume).toInt().coerceIn(-32768, 32767).toShort()
                val mixR = (vR * voiceVolume + mR * musicVolume).toInt().coerceIn(-32768, 32767).toShort()

                outputStream.writeShort(java.lang.Short.reverseBytes(mixL).toInt())
                outputStream.writeShort(java.lang.Short.reverseBytes(mixR).toInt())
                totalPcmBytes += 4
            }

            voiceStream.close()
            musicStream.close()
            outputStream.close()

            val randomAccessFile = RandomAccessFile(destWavFile, "rw")
            randomAccessFile.seek(0)
            val wavHeader = getWavHeader(totalPcmBytes, targetSampleRate, outChannels)
            randomAccessFile.write(wavHeader)
            randomAccessFile.close()

            onProgress(1.0f)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error in mixAudioFiles", e)
            false
        } finally {
            tempVoicePcm.delete()
            tempMusicPcm.delete()
        }
    }

    suspend fun createVideoFromPhotoAndAudio(
        context: Context,
        imageUris: List<Uri>,
        audioUri: Uri,
        destVideoFile: File,
        onProgress: (Float) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        var audioExtractor: MediaExtractor? = null
        var videoCodec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        val tempWav = File(context.cacheDir, "temp_music_photo.wav")
        val tempM4a = File(context.cacheDir, "temp_music_photo.m4a")
        try {
            onProgress(0.1f)
            convertToWav(context, audioUri, tempWav) { }
            onProgress(0.3f)
            val formatWav = MediaExtractor()
            var sRate = 44100
            var chans = 2
            try {
                formatWav.setDataSource(tempWav.absolutePath)
                val tIdx = selectTrack(formatWav, "audio/")
                if (tIdx >= 0) {
                    val fmt = formatWav.getTrackFormat(tIdx)
                    if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) chans = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
            } catch(e:Exception){} finally { formatWav.release() }
            
            wavToM4a(tempWav, tempM4a, sRate, chans) { }
            onProgress(0.5f)

            audioExtractor = MediaExtractor()
            audioExtractor.setDataSource(tempM4a.absolutePath)

            val audioTrackIdx = selectTrack(audioExtractor, "audio/")
            if (audioTrackIdx < 0) return@withContext false
            audioExtractor.selectTrack(audioTrackIdx)
            val audioFormat = audioExtractor.getTrackFormat(audioTrackIdx)
            val durationUs = if (audioFormat.containsKey(MediaFormat.KEY_DURATION)) audioFormat.getLong(MediaFormat.KEY_DURATION) else 10000000L

            val bitmaps = imageUris.mapNotNull { uri ->
                val imageStream = context.contentResolver.openInputStream(uri) ?: return@mapNotNull null
                val originalBitmap = BitmapFactory.decodeStream(imageStream)
                imageStream.close()
                
                val outputBitmap = Bitmap.createBitmap(720, 720, Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(outputBitmap)
                canvas.drawColor(android.graphics.Color.BLACK)
                
                val scale = minOf(720f / originalBitmap.width, 720f / originalBitmap.height)
                val scaledWidth = (originalBitmap.width * scale).toInt()
                val scaledHeight = (originalBitmap.height * scale).toInt()
                
                val scaledOriginal = Bitmap.createScaledBitmap(originalBitmap, scaledWidth, scaledHeight, true)
                val left = (720 - scaledWidth) / 2f
                val top = (720 - scaledHeight) / 2f
                
                canvas.drawBitmap(scaledOriginal, left, top, null)
                if (originalBitmap != scaledOriginal) {
                    originalBitmap.recycle()
                }
                
                outputBitmap
            }
            if (bitmaps.isEmpty()) return@withContext false

            val videoWidth = 720
            val videoHeight = 720
            val videoFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, videoWidth, videoHeight)
            videoFormat.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            videoFormat.setInteger(MediaFormat.KEY_BIT_RATE, 2000000)
            videoFormat.setInteger(MediaFormat.KEY_FRAME_RATE, 10)
            videoFormat.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)

            videoCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            videoCodec.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val inputSurface = videoCodec.createInputSurface()
            videoCodec.start()

            muxer = MediaMuxer(destVideoFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var outVideoTrackIdx = -1
            val outAudioTrackIdx = muxer.addTrack(audioFormat)

            val bufferInfo = MediaCodec.BufferInfo()
            val frameDurationUs = 100000L
            var currentVideoTimeUs = 0L

            var isVideoDone = false
            var isAudioDone = false
            val buffer = ByteBuffer.allocateDirect(1024 * 256)
            val aBufferInfo = MediaCodec.BufferInfo()

            while (!isVideoDone) {
                val currentPhotoIndex = minOf((currentVideoTimeUs.toFloat() / durationUs * bitmaps.size).toInt(), bitmaps.size - 1).coerceAtLeast(0)
                val bitmap = bitmaps[currentPhotoIndex]

                try {
                    val canvas = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        inputSurface.lockHardwareCanvas()
                    } else {
                        inputSurface.lockCanvas(null)
                    }
                    canvas.drawBitmap(bitmap, 0f, 0f, null)
                    inputSurface.unlockCanvasAndPost(canvas)
                } catch(e: Exception) { Log.e(TAG, "Canvas err", e) }

                currentVideoTimeUs += frameDurationUs
                if (currentVideoTimeUs >= durationUs) {
                    videoCodec.signalEndOfInputStream()
                    isVideoDone = true
                }

                var outputBufferIndex = videoCodec.dequeueOutputBuffer(bufferInfo, 10000)
                while (outputBufferIndex >= 0) {
                    if (bufferInfo.size > 0 && outVideoTrackIdx >= 0) {
                        val encodedData = videoCodec.getOutputBuffer(outputBufferIndex)!!
                        muxer.writeSampleData(outVideoTrackIdx, encodedData, bufferInfo)
                    }
                    videoCodec.releaseOutputBuffer(outputBufferIndex, false)
                    outputBufferIndex = videoCodec.dequeueOutputBuffer(bufferInfo, 0)
                }

                if (outputBufferIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    outVideoTrackIdx = muxer.addTrack(videoCodec.outputFormat)
                    muxer.start()
                }

                onProgress(0.5f + (currentVideoTimeUs.toFloat() / durationUs).coerceIn(0f, 0.25f))
            }

            while (!isAudioDone) {
                aBufferInfo.offset = 0
                aBufferInfo.size = audioExtractor.readSampleData(buffer, 0)
                if (aBufferInfo.size < 0) {
                    isAudioDone = true
                    break
                }
                val sampleTime = audioExtractor.sampleTime
                aBufferInfo.presentationTimeUs = sampleTime
                aBufferInfo.flags = audioExtractor.sampleFlags

                muxer.writeSampleData(outAudioTrackIdx, buffer, aBufferInfo)
                onProgress(0.75f + (sampleTime.toFloat() / durationUs).coerceIn(0f, 0.25f))
                audioExtractor.advance()
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error in createVideoFromPhotoAndAudio", e)
            false
        } finally {
            audioExtractor?.release()
            try { videoCodec?.stop(); videoCodec?.release() } catch (ignored: Exception) {}
            try { muxer?.stop(); muxer?.release() } catch (ignored: Exception) {}
            tempWav.delete()
            tempM4a.delete()
        }
    }

    private fun getWavHeader(pcmLength: Long, sampleRate: Int, channels: Int): ByteArray {
        val totalDataLen = pcmLength + 36
        val byteRate = sampleRate * channels * 2
        val header = ByteArray(44)
        header[0] = 'R'.code.toByte()
        header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte()
        header[3] = 'F'.code.toByte()
        header[4] = (totalDataLen and 0xff).toByte()
        header[5] = (totalDataLen shr 8 and 0xff).toByte()
        header[6] = (totalDataLen shr 16 and 0xff).toByte()
        header[7] = (totalDataLen shr 24 and 0xff).toByte()
        header[8] = 'W'.code.toByte()
        header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte()
        header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte()
        header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte()
        header[15] = ' '.code.toByte()
        header[16] = 16
        header[17] = 0
        header[18] = 0
        header[19] = 0
        header[20] = 1
        header[21] = 0
        header[22] = channels.toByte()
        header[23] = 0
        header[24] = (sampleRate and 0xff).toByte()
        header[25] = (sampleRate shr 8 and 0xff).toByte()
        header[26] = (sampleRate shr 16 and 0xff).toByte()
        header[27] = (sampleRate shr 24 and 0xff).toByte()
        header[28] = (byteRate and 0xff).toByte()
        header[29] = (byteRate shr 8 and 0xff).toByte()
        header[30] = (byteRate shr 16 and 0xff).toByte()
        header[31] = (byteRate shr 24 and 0xff).toByte()
        header[32] = (channels * 2).toByte()
        header[33] = 0
        header[34] = 16
        header[35] = 0
        header[36] = 'd'.code.toByte()
        header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte()
        header[39] = 'a'.code.toByte()
        header[40] = (pcmLength and 0xff).toByte()
        header[41] = (pcmLength shr 8 and 0xff).toByte()
        header[42] = (pcmLength shr 16 and 0xff).toByte()
        header[43] = (pcmLength shr 24 and 0xff).toByte()
        return header
    }
}

data class AudioInfo(val sampleRate: Int, val channels: Int, val length: Long)
