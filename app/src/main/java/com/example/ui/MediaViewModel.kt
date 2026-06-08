package com.example.ui

import android.app.Application
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.MediaStudioProcessor
import com.example.data.AppDatabase
import com.example.data.MediaItem
import com.example.data.MediaRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import android.os.Environment

class MediaViewModel(application: Application) : AndroidViewModel(application) {
    private val TAG = "MediaViewModel"

    private val repository: MediaRepository
    val allItems: StateFlow<List<MediaItem>>

    init {
        val database = AppDatabase.getDatabase(application)
        repository = MediaRepository(database.mediaDao())
        allItems = repository.allItems.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )
    }

    // Navigation & Workspace State
    private val _activeTool = MutableStateFlow<String?>(null)
    val activeTool = _activeTool.asStateFlow()

    fun selectTool(tool: String?) {
        _activeTool.value = tool
        clearPickedFiles()
    }

    // Loader & Progress
    private val _progress = MutableStateFlow(-1f)
    val progress = _progress.asStateFlow()

    private val _statusText = MutableStateFlow("")
    val statusText = _statusText.asStateFlow()

    // Dynamic Player State
    private var mediaPlayer: MediaPlayer? = null
    private val _currentPlayingPath = MutableStateFlow<String?>(null)
    val currentPlayingPath = _currentPlayingPath.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying = _isPlaying.asStateFlow()

    private val _playbackProgress = MutableStateFlow(0f)
    val playbackProgress = _playbackProgress.asStateFlow()

    private val _playbackTimeText = MutableStateFlow("0:00 / 0:00")
    val playbackTimeText = _playbackTimeText.asStateFlow()

    private var playerProgressJob: Job? = null

    // Cutter Preview Player States
    private var cutterPlayer: MediaPlayer? = null
    private val _isCutterPlaying = MutableStateFlow(false)
    val isCutterPlaying = _isCutterPlaying.asStateFlow()

    private val _cutterPlaybackPositionMs = MutableStateFlow(0L)
    val cutterPlaybackPositionMs = _cutterPlaybackPositionMs.asStateFlow()

    private var cutterPlayerJob: Job? = null

    // Picked Assets States
    val pickedAudioCutter = MutableStateFlow<Uri?>(null)
    val cutterStartMs = MutableStateFlow(0L)
    val cutterEndMs = MutableStateFlow(10000L) // Default 10s
    val cutterFileDurationMs = MutableStateFlow(0L)

    val mergeUris = MutableStateFlow<List<Uri>>(emptyList())

    val convertUri = MutableStateFlow<Uri?>(null)
    val convertTarget = MutableStateFlow("WAV") // "WAV", "M4A"

    val extractVideoUri = MutableStateFlow<Uri?>(null)

    val looperUri = MutableStateFlow<Uri?>(null)
    val loopCount = MutableStateFlow(3)

    // Recorder with BGM
    val recordBgmUri = MutableStateFlow<Uri?>(null)
    private val _isRecording = MutableStateFlow(false)
    val isRecording = _isRecording.asStateFlow()

    private val _recordingDurationSeconds = MutableStateFlow(0)
    val recordingDurationSeconds = _recordingDurationSeconds.asStateFlow()

    private var audioRecord: AudioRecord? = null
    private var isRecordingRaw = false
    private var recordThread: Thread? = null
    private var recordedMicFile: File? = null
    private var recordingTimerJob: Job? = null

    // Combine Video + Audio
    val combineVideoUri = MutableStateFlow<Uri?>(null)
    val combineAudioUri = MutableStateFlow<Uri?>(null)

    // Music Mixer
    val mixerVoiceUri = MutableStateFlow<Uri?>(null)
    val mixerMusicUri = MutableStateFlow<Uri?>(null)
    val mixerVoiceVol = MutableStateFlow(1.0f)
    val mixerMusicVol = MutableStateFlow(0.3f)

    // Add Music to Photo
    val photoImageUris = MutableStateFlow<List<Uri>>(emptyList())
    val photoAudioUri = MutableStateFlow<Uri?>(null)

    // Clear variables
    private fun clearPickedFiles() {
        pickedAudioCutter.value = null
        mergeUris.value = emptyList()
        convertUri.value = null
        extractVideoUri.value = null
        looperUri.value = null
        recordBgmUri.value = null
        combineVideoUri.value = null
        combineAudioUri.value = null
        mixerVoiceUri.value = null
        mixerMusicUri.value = null
        photoImageUris.value = emptyList()
        photoAudioUri.value = null
        _progress.value = -1f
        _statusText.value = ""
    }

    // Media Player Controller methods
    fun playMedia(filePath: String) {
        viewModelScope.launch {
            try {
                if (mediaPlayer?.isPlaying == true && _currentPlayingPath.value == filePath) {
                    pauseMedia()
                    return@launch
                }

                if (_currentPlayingPath.value == filePath && mediaPlayer != null) {
                    resumeMedia()
                    return@launch
                }

                stopMediaPlayback()

                val player = MediaPlayer()
                player.setDataSource(filePath)
                player.prepare()
                player.start()

                mediaPlayer = player
                _currentPlayingPath.value = filePath
                _isPlaying.value = true

                startPlayerProgressTracker()
            } catch (e: Exception) {
                Log.e(TAG, "Error playing media", e)
            }
        }
    }

    private fun startPlayerProgressTracker() {
        playerProgressJob?.cancel()
        playerProgressJob = viewModelScope.launch {
            while (_isPlaying.value && mediaPlayer != null) {
                try {
                    val current = mediaPlayer?.currentPosition ?: 0
                    val total = mediaPlayer?.duration ?: 1
                    _playbackProgress.value = current.toFloat() / total
                    _playbackTimeText.value = "${formatMs(current.toLong())} / ${formatMs(total.toLong())}"
                    delay(250)
                } catch (ignored: Exception) {
                    break
                }
            }
        }
    }

    fun pauseMedia() {
        try {
            mediaPlayer?.pause()
            _isPlaying.value = false
        } catch (e: Exception) {
            Log.e(TAG, "Error pausing media", e)
        }
    }

    fun resumeMedia() {
        try {
            mediaPlayer?.start()
            _isPlaying.value = true
            startPlayerProgressTracker()
        } catch (e: Exception) {
            Log.e(TAG, "Error resuming media", e)
        }
    }

    private fun stopMediaPlayback() {
        try {
            _isPlaying.value = false
            playerProgressJob?.cancel()
            mediaPlayer?.stop()
            mediaPlayer?.release()
            mediaPlayer = null
        } catch (ignored: Exception) {}
    }

    fun deleteItem(item: MediaItem) {
        viewModelScope.launch {
            try {
                if (_currentPlayingPath.value == item.filePath) {
                    stopMediaPlayback()
                    _currentPlayingPath.value = null
                }
                val file = File(item.filePath)
                if (file.exists()) {
                    file.delete()
                }
                repository.deleteById(item.id)
            } catch (e: Exception) {
                Log.e(TAG, "Error deleting item", e)
            }
        }
    }

    // 1. Audio Cutter Action
    fun executeTrim() {
        val uri = pickedAudioCutter.value ?: return
        val start = cutterStartMs.value
        val end = cutterEndMs.value
        _statusText.value = "Trimming audio..."
        _progress.value = 0f

        viewModelScope.launch {
            val caller = if (_activeTool.value == "Ringtone") "Ringtone" else "Cutter"
            val outName = getOutputFileName(uri, caller, "m4a")
            val destination = createStudioOutputFile(outName)
            val tempWav = File(getApplication<Application>().cacheDir, "temp_trim_out.wav")
            val trimSuccess = MediaStudioProcessor.trimAudio(
                getApplication(), uri, tempWav, start, end
            ) { _progress.value = it * 0.5f }

            var success = false
            if (trimSuccess) {
                _statusText.value = "Compressing audio to m4a..."
                success = MediaStudioProcessor.wavToM4a(tempWav, destination) { _progress.value = 0.5f + it * 0.5f }
                tempWav.delete()
            }

            if (success) {
                val caller = if (_activeTool.value == "Ringtone") "Ringtone" else "Cutter"
                saveOutputToDatabase(destination, caller)
                _statusText.value = "Success! Trimmed audio saved."
                _progress.value = 1.0f
                delay(1000)
                _progress.value = -1f
            } else {
                _statusText.value = "Error: Trim operation failed."
                _progress.value = -1f
            }
        }
    }

    // 2. Merge Audio Action
    fun executeMerge() {
        val uris = mergeUris.value
        if (uris.isEmpty()) return
        _statusText.value = "Merging multiple files..."
        _progress.value = 0f

        viewModelScope.launch {
            val outName = getOutputFileName(uris.firstOrNull(), "Merge", "m4a")
            val destination = createStudioOutputFile(outName)
            val tempWav = File(getApplication<Application>().cacheDir, "temp_merge_out.wav")
            val mergeSuccess = MediaStudioProcessor.mergeAudio(
                getApplication(), uris, tempWav
            ) { _progress.value = it * 0.5f }

            var success = false
            if (mergeSuccess) {
                _statusText.value = "Compressing audio to m4a..."
                success = MediaStudioProcessor.wavToM4a(tempWav, destination) { _progress.value = 0.5f + it * 0.5f }
                tempWav.delete()
            }

            if (success) {
                saveOutputToDatabase(destination, "Merge")
                _statusText.value = "Success! Merged audio saved."
                _progress.value = 1.0f
                delay(1000)
                _progress.value = -1f
            } else {
                _statusText.value = "Error: Merge operation failed."
                _progress.value = -1f
            }
        }
    }

    // 3. Audio Converter Action
    fun executeConvert() {
        val uri = convertUri.value ?: return
        val ext = convertTarget.value
        _statusText.value = "Converting audio to $ext..."
        _progress.value = 0f

        viewModelScope.launch {
            val caller = if (_activeTool.value == "VideoToMP3") "VideoToMP3" else "Converter"
            val targetExt = ext.lowercase()
            val outName = getOutputFileName(uri, caller, targetExt)
            val destination = createStudioOutputFile(outName)
            val success = if (ext == "WAV") {
                MediaStudioProcessor.convertToWav(getApplication(), uri, destination) { _progress.value = it }
            } else {
                // If AAC / M4A intermediate
                val tempWav = File(getApplication<Application>().cacheDir, "temp_convert.wav")
                val decoded = MediaStudioProcessor.convertToWav(getApplication(), uri, tempWav) { _progress.value = it * 0.5f }
                if (decoded) {
                    val encoded = MediaStudioProcessor.wavToM4a(tempWav, destination) { _progress.value = 0.5f + it * 0.5f }
                    tempWav.delete()
                    encoded
                } else {
                    false
                }
            }

            if (success) {
                saveOutputToDatabase(destination, "Converter")
                _statusText.value = "Success! Converted audio saved."
                _progress.value = 1.0f
                delay(1000)
                _progress.value = -1f
            } else {
                _statusText.value = "Error: Conversion failed."
                _progress.value = -1f
            }
        }
    }

    // 4. Extract Audio from Video
    fun executeExtract(toolType: String = "Extractor") {
        val uri = extractVideoUri.value ?: return
        _statusText.value = "Extracting soundtrack..."
        _progress.value = 0f

        viewModelScope.launch {
            val outName = getOutputFileName(uri, toolType, "m4a")
            val destination = createStudioOutputFile(outName)
            val success = MediaStudioProcessor.extractAudioFromVideo(
                getApplication(), uri, destination
            ) { _progress.value = it }

            if (success) {
                saveOutputToDatabase(destination, toolType)
                _statusText.value = "Success! Extracted soundtrack saved."
                _progress.value = 1.0f
                delay(1000)
                _progress.value = -1f
            } else {
                _statusText.value = "Error: Audio extraction failed."
                _progress.value = -1f
            }
        }
    }

    // 5. Audio Looper Action
    fun executeLoop() {
        val uri = looperUri.value ?: return
        val loops = loopCount.value
        _statusText.value = "Looping audio $loops times..."
        _progress.value = 0f

        viewModelScope.launch {
            val outName = getOutputFileName(uri, "Looper", "m4a")
            val destination = createStudioOutputFile(outName)
            val tempWav = File(getApplication<Application>().cacheDir, "temp_loop_out.wav")
            val loopSuccess = MediaStudioProcessor.loopAudio(
                getApplication(), uri, tempWav, loops
            ) { _progress.value = it * 0.5f }

            var success = false
            if (loopSuccess) {
                _statusText.value = "Compressing audio to m4a..."
                success = MediaStudioProcessor.wavToM4a(tempWav, destination) { _progress.value = 0.5f + it * 0.5f }
                tempWav.delete()
            }

            if (success) {
                saveOutputToDatabase(destination, "Looper")
                _statusText.value = "Success! Looped audio saved."
                _progress.value = 1.0f
                delay(1000)
                _progress.value = -1f
            } else {
                _statusText.value = "Error: Looping failed."
                _progress.value = -1f
            }
        }
    }

    // 6. Audio Mixer Action (Add BGM to Voice)
    fun executeMix() {
        val voice = mixerVoiceUri.value ?: return
        val music = mixerMusicUri.value ?: return
        val vVol = mixerVoiceVol.value
        val mVol = mixerMusicVol.value

        _statusText.value = "Mixing soundtracks..."
        _progress.value = 0f

        viewModelScope.launch {
            val outName = getOutputFileName(voice, "AddBGM", "m4a")
            val destination = createStudioOutputFile(outName)
            val tempWav = File(getApplication<Application>().cacheDir, "temp_mix_out.wav")
            val mixSuccess = MediaStudioProcessor.mixAudioFiles(
                getApplication(), voice, music, tempWav, vVol, mVol
            ) { _progress.value = it * 0.5f }

            var success = false
            if (mixSuccess) {
                _statusText.value = "Compressing audio to m4a..."
                success = MediaStudioProcessor.wavToM4a(tempWav, destination) { _progress.value = 0.5f + it * 0.5f }
                tempWav.delete()
            }

            if (success) {
                saveOutputToDatabase(destination, "AddBGM")
                _statusText.value = "Success! Mixed soundtrack saved."
                _progress.value = 1.0f
                delay(1000)
                _progress.value = -1f
            } else {
                _statusText.value = "Error: Mixed operation failed."
                _progress.value = -1f
            }
        }
    }

    // 7. Combine Video and Audio Action
    fun executeCombineVideoAudio() {
        val vUri = combineVideoUri.value ?: return
        val aUri = combineAudioUri.value ?: return
        _statusText.value = "Combining video & audio track..."
        _progress.value = 0f

        viewModelScope.launch {
            val outName = getOutputFileName(vUri, "CombineVE", "mp4")
            val destination = createStudioOutputFile(outName)
            val success = MediaStudioProcessor.combineVideoAndAudio(
                getApplication(), vUri, aUri, destination
            ) { _progress.value = it }

            if (success) {
                saveOutputToDatabase(destination, "CombineVE")
                _statusText.value = "Success! Combined video saved."
                _progress.value = 1.0f
                delay(1000)
                _progress.value = -1f
            } else {
                _statusText.value = "Error: Combination failed."
                _progress.value = -1f
            }
        }
    }

    // 8. Add Music to Photo Action
    fun executePhotoMusicSlider() {
        val imgs = photoImageUris.value
        if (imgs.isEmpty()) return
        val audio = photoAudioUri.value ?: return
        _statusText.value = "Generating video from photo..."
        _progress.value = 0f

        viewModelScope.launch {
            val outName = getOutputFileName(imgs.first(), "MusicPhoto", "mp4")
            val destination = createStudioOutputFile(outName)
            val success = MediaStudioProcessor.createVideoFromPhotoAndAudio(
                getApplication(), imgs, audio, destination
            ) { _progress.value = it }

            if (success) {
                saveOutputToDatabase(destination, "MusicPhoto")
                _statusText.value = "Success! Dynamic video card created."
                _progress.value = 1.0f
                delay(1000)
                _progress.value = -1f
            } else {
                _statusText.value = "Error: Video generations failed."
                _progress.value = -1f
            }
        }
    }

    // 9. Recorder Hooks
    fun startMicrophoneRecording() {
        val sampleRate = 44100
        val channelConfig = AudioFormat.CHANNEL_IN_MONO
        val audioFormat = AudioFormat.ENCODING_PCM_16BIT
        val minBufferSize = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)
        if (minBufferSize == AudioRecord.ERROR || minBufferSize == AudioRecord.ERROR_BAD_VALUE) {
            _statusText.value = "Hardware recording not available."
            return
        }

        try {
            audioRecord = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                channelConfig,
                audioFormat,
                minBufferSize * 2
            )

            audioRecord?.startRecording()
            isRecordingRaw = true
            _isRecording.value = true
            _recordingDurationSeconds.value = 0
            _statusText.value = "Recording mic feed..."

            val voiceFile = File(getApplication<Application>().cacheDir, "recording_mic.pcm")
            recordedMicFile = voiceFile

            recordThread = Thread {
                val fos = FileOutputStream(voiceFile)
                val buffer = ByteArray(minBufferSize)
                while (isRecordingRaw) {
                    val read = audioRecord?.read(buffer, 0, buffer.size) ?: 0
                    if (read > 0) {
                        fos.write(buffer, 0, read)
                    }
                }
                fos.close()
            }.apply { start() }

            // Timer task
            recordingTimerJob = viewModelScope.launch {
                while (_isRecording.value) {
                    delay(1000)
                    _recordingDurationSeconds.value += 1
                }
            }
        } catch (e: SecurityException) {
            _statusText.value = "Permission Denied: Mic permission required."
        } catch (e: Exception) {
            Log.e(TAG, "Error starting voice recording", e)
            _statusText.value = "Error starting hardware recording."
        }
    }

    fun stopAndProcessRecording() {
        isRecordingRaw = false
        recordingTimerJob?.cancel()
        try {
            audioRecord?.stop()
            audioRecord?.release()
        } catch (ignored: Exception) {}
        audioRecord = null
        _isRecording.value = false

        val micFile = recordedMicFile ?: return
        if (!micFile.exists() || micFile.length() <= 0) {
            _statusText.value = "Recorded file is empty."
            return
        }

        val bgm = recordBgmUri.value
        _statusText.value = "Processing and mixing audio..."
        _progress.value = 0f

        viewModelScope.launch {
            val outName = getOutputFileName(null, "Recorder", "m4a")
            val destination = createStudioOutputFile(outName)

            // Convert raw PCM to a clean WAV first
            val wavFile = File(getApplication<Application>().cacheDir, "voice_temp_record.wav")
            val rawToWavSuccess = convertRawPcmToWav(micFile, wavFile, 44100, 1)

            if (rawToWavSuccess) {
                val tempWav = File(getApplication<Application>().cacheDir, "temp_mix_out.wav")
                var mixSuccess = false
                if (bgm != null) {
                    // Mix Voice WAV with Background Music Uri!
                    mixSuccess = MediaStudioProcessor.mixAudioFiles(
                        getApplication(), Uri.fromFile(wavFile), bgm, tempWav, 1.0f, 0.4f
                    ) { _progress.value = it * 0.5f }
                }

                val targetWav = if (mixSuccess) tempWav else wavFile
                _statusText.value = "Compressing audio to m4a..."
                val compressedSuccess = MediaStudioProcessor.wavToM4a(targetWav, destination) { _progress.value = 0.5f + it * 0.5f }
                tempWav.delete()
                
                if (compressedSuccess) {
                    saveOutputToDatabase(destination, "Recorder")
                    _statusText.value = "Success! Multi-track mix saved."
                    _progress.value = 1.0f
                    delay(1000)
                    _progress.value = -1f
                } else {
                    _statusText.value = "Failed processing recording."
                    _progress.value = -1f
                    delay(1000)
                    _progress.value = -1f
                }
            } else {
                _statusText.value = "Error creating wav file."
                _progress.value = -1f
            }

            // Cleanup temp
            wavFile.delete()
            micFile.delete()
        }
    }

    private suspend fun convertRawPcmToWav(rawFile: File, wavFile: File, sampleRate: Int, channels: Int): Boolean = withContext(Dispatchers.IO) {
        val fis = FileInputStream(rawFile)
        val fos = FileOutputStream(wavFile)
        val placeholder = ByteArray(44)
        fos.write(placeholder)

        val buffer = ByteArray(4096)
        var totalBytes = 0L
        while (true) {
            val read = fis.read(buffer)
            if (read < 0) break
            fos.write(buffer, 0, read)
            totalBytes += read
        }
        fis.close()
        fos.close()

        val randomAccessFile = RandomAccessFile(wavFile, "rw")
        randomAccessFile.seek(0)
        val header = getInlineWavHeader(totalBytes, sampleRate, channels)
        randomAccessFile.write(header)
        randomAccessFile.close()
        true
    }

    private fun getInlineWavHeader(pcmLength: Long, sampleRate: Int, channels: Int): ByteArray {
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

    // Auxiliary Persistence Helpers
    private fun getOutputFileName(baseUri: Uri?, toolType: String, ext: String): String {
        val defaultName = "${toolType.lowercase()}_${System.currentTimeMillis()}.$ext"
        if (baseUri == null) return defaultName
        val originalName = com.example.getFileNameFromUri(getApplication(), baseUri) ?: return defaultName
        val nameWithoutExt = originalName.substringBeforeLast(".")
        return "${nameWithoutExt}_$toolType.$ext"
    }

    private fun createStudioOutputFile(fileName: String): File {
        val rootDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "SoundLab")
        try {
            if (!rootDir.exists()) rootDir.mkdirs()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return File(rootDir, fileName)
    }

    private suspend fun saveOutputToDatabase(file: File, toolType: String) = withContext(Dispatchers.IO) {
        var durationMs = 0L
        try {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(file.absolutePath)
            val durStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            durationMs = durStr?.toLongOrNull() ?: 0L
            retriever.release()
        } catch (ignored: Exception) {}

        repository.insert(
            MediaItem(
                fileName = file.name,
                filePath = file.absolutePath,
                fileSize = file.length(),
                durationMs = durationMs,
                toolType = toolType
            )
        )
    }

    fun updateCutterDuration(context: Context, uri: Uri) {
        releaseCutterPlayer()
        viewModelScope.launch {
            try {
                val retriever = MediaMetadataRetriever()
                val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                if (pfd != null) {
                    retriever.setDataSource(pfd.fileDescriptor)
                    pfd.close()
                    val durStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    val dur = durStr?.toLongOrNull() ?: 10000L
                    cutterFileDurationMs.value = dur
                    cutterStartMs.value = 0L
                    cutterEndMs.value = if (dur > 15000L) 15000L else dur
                }
                retriever.release()
            } catch (e: Exception) {
                cutterFileDurationMs.value = 10000L
                cutterStartMs.value = 0L
                cutterEndMs.value = 10000L
            }
        }
    }

    fun toggleCutterPlayback(context: Context, uri: Uri, startMs: Long, endMs: Long) {
        if (_isCutterPlaying.value) {
            stopCutterPlayback()
        } else {
            startCutterPlayback(context, uri, startMs, endMs)
        }
    }

    private fun startCutterPlayback(context: Context, uri: Uri, startMs: Long, endMs: Long) {
        try {
            if (cutterPlayer == null) {
                cutterPlayer = MediaPlayer()
                cutterPlayer?.setDataSource(context, uri)
                cutterPlayer?.prepare()
            }
            cutterPlayer?.seekTo(startMs.toInt())
            cutterPlayer?.start()
            _isCutterPlaying.value = true

            cutterPlayerJob?.cancel()
            cutterPlayerJob = viewModelScope.launch {
                while (_isCutterPlaying.value == true && cutterPlayer != null) {
                    val pos = cutterPlayer?.currentPosition?.toLong() ?: 0L
                    _cutterPlaybackPositionMs.value = pos
                    if (pos >= endMs) {
                        stopCutterPlayback()
                        break
                    }
                    delay(50)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            stopCutterPlayback()
        }
    }

    private fun stopCutterPlayback() {
        cutterPlayer?.pause()
        _isCutterPlaying.value = false
        cutterPlayerJob?.cancel()
    }

    private fun releaseCutterPlayer() {
        stopCutterPlayback()
        cutterPlayer?.release()
        cutterPlayer = null
    }

    private fun formatMs(ms: Long): String {
        val seconds = (ms / 1000) % 60
        val minutes = (ms / (1000 * 60)) % 60
        return String.format("%d:%02d", minutes, seconds)
    }

    override fun onCleared() {
        stopMediaPlayback()
        releaseCutterPlayer()
        super.onCleared()
    }
}
