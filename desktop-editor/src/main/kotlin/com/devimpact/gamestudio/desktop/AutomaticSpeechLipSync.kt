package com.devimpact.gamestudio.desktop

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * Offline speech-to-viseme analysis backed by real command-line engines:
 * whisper.cpp (ASR) and Montreal Forced Aligner (phoneme-level alignment).
 *
 * The executables, Whisper model, MFA pronunciation dictionary and acoustic
 * model are external runtime prerequisites; this class never fabricates a
 * transcript or phoneme timing when a tool is missing or fails.
 */
data class SpeechLipSyncToolchain(
    val whisperExecutable: String,
    val whisperModel: File,
    val alignerExecutable: String,
    val pronunciationDictionary: File,
    val acousticModel: File,
    val processTimeoutSeconds: Long = 900
) {
    init {
        require(whisperExecutable.isNotBlank())
        require(alignerExecutable.isNotBlank())
        require(whisperModel.isFile) { "Whisper model file does not exist: $whisperModel" }
        require(pronunciationDictionary.isFile) { "MFA pronunciation dictionary does not exist: $pronunciationDictionary" }
        require(acousticModel.exists()) { "MFA acoustic model does not exist: $acousticModel" }
        require(processTimeoutSeconds > 0)
    }
}

data class AlignedPhoneme(
    val symbol: String,
    val startSeconds: Double,
    val endSeconds: Double,
    val viseme: String
) {
    init {
        require(symbol.isNotBlank())
        require(startSeconds.isFinite() && endSeconds.isFinite())
        require(startSeconds >= 0.0 && endSeconds > startSeconds)
    }
}

data class AlignedWord(val text: String, val startSeconds: Double, val endSeconds: Double)

data class SpeechLipSyncAnalysis(
    val transcript: String,
    val language: String,
    val words: List<AlignedWord>,
    val phonemes: List<AlignedPhoneme>,
    val durationSeconds: Double,
    val engineDescription: String
) {
    init {
        require(transcript.isNotBlank())
        require(durationSeconds.isFinite() && durationSeconds > 0.0)
        require(phonemes.zipWithNext().all { (a, b) -> a.startSeconds <= b.startSeconds })
        require(phonemes.all { it.endSeconds <= durationSeconds + 0.05 })
    }

    /** Sampled viseme weights with temporal overlap for smooth coarticulation. */
    fun sampleVisemes(timeSeconds: Double, anticipationSeconds: Double = 0.035): Map<String, Float> {
        require(timeSeconds.isFinite())
        require(anticipationSeconds.isFinite() && anticipationSeconds >= 0.0)
        if (timeSeconds < 0.0 || timeSeconds > durationSeconds || phonemes.isEmpty()) {
            return emptyMap()
        }
        val active = phonemes.mapNotNull { segment ->
            val start = segment.startSeconds - anticipationSeconds
            val end = segment.endSeconds
            if (timeSeconds < start || timeSeconds > end) return@mapNotNull null
            val fadeIn = if (anticipationSeconds == 0.0) 1.0 else
                ((timeSeconds - start) / anticipationSeconds).coerceIn(0.0, 1.0)
            val fadeOutDuration = minOf(0.045, (end - segment.startSeconds) * 0.35)
            val fadeOut = if (fadeOutDuration <= 0.0) 1.0 else
                ((end - timeSeconds) / fadeOutDuration).coerceIn(0.0, 1.0)
            segment.viseme to minOf(fadeIn, fadeOut).toFloat()
        }.filter { it.second > 0f }
        if (active.isEmpty()) return emptyMap()
        val totals = active.groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }
        val total = totals.values.sum().coerceAtLeast(0.0001f)
        return totals.mapValues { (_, weight) -> (weight / total).coerceIn(0f, 1f) }
    }

    fun toManualCueTrack(): String = phonemes
        .distinctBy { it.startSeconds to it.viseme }
        .joinToString(",") { "${"%.3f".format(java.util.Locale.ROOT, it.startSeconds)}=${it.viseme}" }
}

/**
 * Performs actual offline recognition and phone alignment. Input must be a
 * readable WAV file accepted by both configured engines. MFA supplies phone
 * boundaries; word-level Whisper timestamps are deliberately not mislabelled
 * as phoneme alignment.
 */
class WhisperCppMfaSpeechAnalyzer(private val toolchain: SpeechLipSyncToolchain) {
    fun analyze(wavFile: File, language: String): SpeechLipSyncAnalysis {
        require(wavFile.isFile && wavFile.length() > 44L) { "Select a non-empty WAV audio file." }
        require(language.matches(Regex("[A-Za-z]{2,3}([_-][A-Za-z]{2,8})?"))) {
            "Use a valid language code such as en, fr, or ar."
        }
        val duration = wavDurationSeconds(wavFile)
        require(duration > 0.0) { "The WAV file has no playable audio duration." }

        val workspace = Files.createTempDirectory("gplatform-lipsync-")
        try {
            val transcript = recognize(wavFile, language, workspace)
            require(transcript.isNotBlank()) { "Whisper returned an empty transcript; no alignment was attempted." }
            val corpus = workspace.resolve("corpus")
            val output = workspace.resolve("aligned")
            Files.createDirectories(corpus)
            Files.createDirectories(output)
            val corpusAudio = corpus.resolve("speech.wav")
            Files.copy(wavFile.toPath(), corpusAudio)
            Files.writeString(corpus.resolve("speech.lab"), transcript, StandardCharsets.UTF_8)

            runCommand(
                listOf(
                    toolchain.alignerExecutable, "align", "--single_speaker", "--clean",
                    "--output_format", "long_textgrid", corpus.toString(),
                    toolchain.pronunciationDictionary.absolutePath,
                    toolchain.acousticModel.absolutePath,
                    output.toString()
                ),
                workspace.resolve("mfa.log").toFile()
            )
            val textGrid = output.resolve("speech.TextGrid")
            require(Files.isRegularFile(textGrid)) {
                "Montreal Forced Aligner completed without producing speech.TextGrid."
            }
            val textGridContent = Files.readString(textGrid)
            val phones = parseTier(textGridContent, "phones")
            require(phones.isNotEmpty()) {
                "MFA output has no 'phones' interval tier; phoneme-level timing is unavailable."
            }
            val words = parseTier(textGridContent, "words")
                .filter { it.text.isNotBlank() && it.text != "<eps>" }
                .map { AlignedWord(it.text, it.start, it.end) }
            val alignedPhones = phones
                .filter { it.text.isNotBlank() && it.text != "sil" && it.text != "sp" && it.text != "spn" }
                .map { interval ->
                    AlignedPhoneme(
                        interval.text,
                        interval.start,
                        interval.end,
                        PhonemeVisemeMap.visemeFor(interval.text)
                    )
                }
            require(alignedPhones.isNotEmpty()) { "The aligned speech contains no usable phonemes." }
            require(alignedPhones.all { it.endSeconds <= duration + 0.05 }) {
                "MFA returned phoneme boundaries beyond the source audio duration."
            }
            return SpeechLipSyncAnalysis(
                transcript.trim(),
                language,
                words,
                alignedPhones,
                duration,
                "whisper.cpp + Montreal Forced Aligner"
            )
        } finally {
            workspace.toFile().deleteRecursively()
        }
    }

    private fun recognize(audio: File, language: String, workspace: Path): String {
        val prefix = workspace.resolve("transcript").toString()
        runCommand(
            listOf(
                toolchain.whisperExecutable, "-m", toolchain.whisperModel.absolutePath,
                "-f", audio.absolutePath, "-l", language, "-otxt", "-of", prefix
            ),
            workspace.resolve("whisper.log").toFile()
        )
        val transcriptFile = workspace.resolve("transcript.txt")
        require(Files.isRegularFile(transcriptFile)) {
            "whisper.cpp did not produce transcript.txt. Check its version and command-line options."
        }
        return Files.readString(transcriptFile, StandardCharsets.UTF_8).trim()
    }

    private fun runCommand(arguments: List<String>, logFile: File) {
        val process = try {
            ProcessBuilder(arguments).redirectErrorStream(true).redirectOutput(logFile).start()
        } catch (failure: Exception) {
            throw IllegalStateException(
                "Could not start '${arguments.first()}'. Install the configured speech tool and verify its executable path.",
                failure
            )
        }
        val completed = process.waitFor(toolchain.processTimeoutSeconds, TimeUnit.SECONDS)
        if (!completed) {
            process.destroyForcibly()
            throw IllegalStateException("Speech analysis timed out after ${toolchain.processTimeoutSeconds} seconds.")
        }
        if (process.exitValue() != 0) {
            val details = if (logFile.isFile) logFile.readText().takeLast(6000) else "No process log was produced."
            throw IllegalStateException(
                "Speech tool exited with code ${process.exitValue()}: ${arguments.first()}\n$details"
            )
        }
    }

    private data class Interval(val text: String, val start: Double, val end: Double)

    private fun parseTier(textGrid: String, tierName: String): List<Interval> {
        val marker = Regex("""name\s*=\s*"${Regex.escape(tierName)}"""")
        val match = marker.find(textGrid) ?: return emptyList()
        val nextTier = Regex("""\n\s*item\s*\[\d+\]\s*:""").find(textGrid, match.range.last + 1)
        val tierText = textGrid.substring(match.range.first, nextTier?.range?.first ?: textGrid.length)
        val intervalPattern = Regex(
            """intervals\s*\[\d+\]\s*:\s*xmin\s*=\s*([0-9.eE+-]+)\s*xmax\s*=\s*([0-9.eE+-]+)\s*text\s*=\s*"([^"]*)""""
        )
        return intervalPattern.findAll(tierText).mapNotNull { found ->
            val start = found.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null
            val end = found.groupValues[2].toDoubleOrNull() ?: return@mapNotNull null
            if (!start.isFinite() || !end.isFinite() || start < 0.0 || end <= start) return@mapNotNull null
            Interval(found.groupValues[3].trim(), start, end)
        }.toList()
    }

    private fun wavDurationSeconds(file: File): Double {
        // RIFF/WAVE duration is derived from the PCM data size and byte rate.
        file.inputStream().use { input ->
            val header = ByteArray(44)
            if (input.read(header) != header.size) return 0.0
            if (String(header, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                String(header, 8, 4, Charsets.US_ASCII) != "WAVE") return 0.0
            fun intAt(offset: Int): Long =
                (header[offset].toLong() and 0xff) or
                    ((header[offset + 1].toLong() and 0xff) shl 8) or
                    ((header[offset + 2].toLong() and 0xff) shl 16) or
                    ((header[offset + 3].toLong() and 0xff) shl 24)
            val byteRate = intAt(28)
            val dataSize = intAt(40)
            if (byteRate <= 0 || dataSize < 0) return 0.0
            return dataSize.toDouble() / byteRate.toDouble()
        }
    }
}

/** ARPABET-style phone groups mapped to the project's existing facial viseme IDs. */
object PhonemeVisemeMap {
    private val groups = mapOf(
        "MBP" to setOf("P", "B", "M", "Pː", "Bː", "Mː"),
        "FV" to setOf("F", "V", "Fː", "Vː"),
        "AA" to setOf("AA", "AE", "AH", "AO", "AW", "AY", "A", "ɑ", "æ", "ʌ", "ɒ"),
        "EE" to setOf("IY", "IH", "EY", "EH", "I", "i", "ɪ", "e", "ɛ"),
        "OH" to setOf("OW", "OY", "O", "ɔ", "o", "əʊ", "ɔɪ"),
        "OO" to setOf("UW", "UH", "U", "u", "ʊ", "ʉ"),
        "L" to setOf("L", "R", "N", "T", "D", "S", "Z", "SH", "ZH", "CH", "JH", "NG", "K", "G"),
        "TH" to setOf("TH", "DH", "θ", "ð")
    )

    fun visemeFor(phoneme: String): String {
        val normalized = phoneme.trim().uppercase().replace(Regex("[0-9]+$"), "")
        return groups.entries.firstOrNull { normalized in it.value.map(String::uppercase) }?.key ?: "REST"
    }
}
