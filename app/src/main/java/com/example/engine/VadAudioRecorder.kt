package com.example.engine

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.log10
import kotlin.math.sqrt

sealed class VadCaptureResult {
    data class Captured(val wavBytes: ByteArray, val pcmSamples: ShortArray, val durationMs: Long) : VadCaptureResult()
    data object SilenceTimeout : VadCaptureResult()
    data class Error(val message: String) : VadCaptureResult()
}

object VadAudioRecorder {

    private const val SAMPLE_RATE = 16000
    private const val FRAME_SAMPLES = 640 // 40ms at 16kHz
    private const val SPEECH_ONSET_RMS = 420.0
    private const val SPEECH_CONTINUE_RMS = 260.0
    private const val MAX_WAIT_FOR_SPEECH_MS = 3800L
    private const val TRAILING_SILENCE_MS = 850L
    private const val MAX_UTTERANCE_MS = 6500L

    suspend fun captureSingleUtterance(
        context: Context,
        onRmsDb: (Float) -> Unit
    ): VadCaptureResult = withContext(Dispatchers.IO) {
        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPerm) {
            return@withContext VadCaptureResult.Error("缺少录音权限")
        }

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(FRAME_SAMPLES * 4)

        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        } catch (_: SecurityException) {
            return@withContext VadCaptureResult.Error("麦克风权限受限")
        } catch (_: Throwable) {
            return@withContext VadCaptureResult.Error("无法初始化麦克风录音器")
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return@withContext VadCaptureResult.Error("麦克风初始化失败（可能正被通话或系统助手占用）")
        }

        val pcmStream = ByteArrayOutputStream()
        val preRollFrames = ArrayDeque<ShortArray>(8)
        val frame = ShortArray(FRAME_SAMPLES)

        try {
            recorder.startRecording()
            val startMs = SystemClock.elapsedRealtime()
            var speechStartedMs = 0L
            var lastVoiceMs = 0L
            var onsetCount = 0
            var hasSpeech = false

            while (isActive) {
                val readCount = recorder.read(frame, 0, frame.size)
                if (readCount <= 0) break

                val rms = computeRms(frame, readCount)
                val db = (20.0 * log10((rms / 32768.0).coerceAtLeast(1e-5))).toFloat().coerceIn(-60f, 0f)
                val meterRms = (((db + 55f) / 45f) * 12f - 2f).coerceIn(-2f, 10f)
                onRmsDb(meterRms)

                val now = SystemClock.elapsedRealtime()
                val copy = frame.copyOf(readCount)

                if (!hasSpeech) {
                    if (preRollFrames.size >= 6) {
                        preRollFrames.removeFirst()
                    }
                    preRollFrames.addLast(copy)

                    if (rms >= SPEECH_ONSET_RMS) {
                        onsetCount++
                        if (onsetCount >= 2) {
                            hasSpeech = true
                            speechStartedMs = now
                            lastVoiceMs = now
                            while (preRollFrames.isNotEmpty()) {
                                writePcm16Le(pcmStream, preRollFrames.removeFirst())
                            }
                        }
                    } else {
                        onsetCount = 0
                        if (now - startMs >= MAX_WAIT_FOR_SPEECH_MS) {
                            return@withContext VadCaptureResult.SilenceTimeout
                        }
                    }
                } else {
                    writePcm16Le(pcmStream, copy)
                    if (rms >= SPEECH_CONTINUE_RMS) {
                        lastVoiceMs = now
                    }
                    val silenceElapsed = now - lastVoiceMs
                    val utterElapsed = now - speechStartedMs
                    if (silenceElapsed >= TRAILING_SILENCE_MS || utterElapsed >= MAX_UTTERANCE_MS) {
                        val pcmBytes = pcmStream.toByteArray()
                        if (pcmBytes.size < SAMPLE_RATE / 4) {
                            return@withContext VadCaptureResult.SilenceTimeout
                        }
                        val pcmSamples = decodePcm16LeBytes(pcmBytes)
                        val wav = wrapPcmBytesAsWav(pcmBytes, SAMPLE_RATE, channels = 1, bitsPerSample = 16)
                        return@withContext VadCaptureResult.Captured(
                            wavBytes = wav,
                            pcmSamples = pcmSamples,
                            durationMs = utterElapsed.coerceAtLeast(1L)
                        )
                    }
                }
            }
            VadCaptureResult.SilenceTimeout
        } catch (t: Throwable) {
            VadCaptureResult.Error("录音采集异常：${t.message ?: "未知错误"}")
        } finally {
            try {
                if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    recorder.stop()
                }
            } catch (_: Throwable) {
            }
            recorder.release()
        }
    }

    private fun computeRms(samples: ShortArray, count: Int): Double {
        if (count <= 0) return 0.0
        var sum = 0.0
        for (i in 0 until count) {
            val s = samples[i].toDouble()
            sum += s * s
        }
        return sqrt(sum / count.toDouble())
    }

    private fun writePcm16Le(out: ByteArrayOutputStream, samples: ShortArray) {
        for (s in samples) {
            out.write(s.toInt() and 0xFF)
            out.write((s.toInt() shr 8) and 0xFF)
        }
    }

    fun encodePcm16ToWav(samples: ShortArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val pcm = ByteArrayOutputStream(samples.size * 2)
        writePcm16Le(pcm, samples)
        return wrapPcmBytesAsWav(pcm.toByteArray(), sampleRate = sampleRate, channels = 1, bitsPerSample = 16)
    }

    fun decodePcm16LeBytes(pcmBytes: ByteArray): ShortArray {
        val count = pcmBytes.size / 2
        return ShortArray(count) { idx ->
            val lo = pcmBytes[idx * 2].toInt() and 0xFF
            val hi = pcmBytes[idx * 2 + 1].toInt()
            ((hi shl 8) or lo).toShort()
        }
    }

    fun wrapPcmBytesAsWav(
        pcmBytes: ByteArray,
        sampleRate: Int = SAMPLE_RATE,
        channels: Int = 1,
        bitsPerSample: Int = 16
    ): ByteArray {
        val totalAudioLen = pcmBytes.size
        val totalDataLen = totalAudioLen + 36
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8

        val header = ByteArray(44)
        header[0] = 'R'.code.toByte()
        header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte()
        header[3] = 'F'.code.toByte()
        writeIntLe(header, 4, totalDataLen)
        header[8] = 'W'.code.toByte()
        header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte()
        header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte()
        header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte()
        header[15] = ' '.code.toByte()
        writeIntLe(header, 16, 16) // PCM chunk size
        writeShortLe(header, 20, 1) // PCM format = 1
        writeShortLe(header, 22, channels)
        writeIntLe(header, 24, sampleRate)
        writeIntLe(header, 28, byteRate)
        writeShortLe(header, 32, blockAlign)
        writeShortLe(header, 34, bitsPerSample)
        header[36] = 'd'.code.toByte()
        header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte()
        header[39] = 'a'.code.toByte()
        writeIntLe(header, 40, totalAudioLen)

        return header + pcmBytes
    }

    private fun writeIntLe(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value shr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }

    private fun writeShortLe(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
    }
}
