package ly.anoma.hex.speech

import android.content.Context
import android.content.res.AssetManager
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

/** OpenCC Simplified-to-Traditional Chinese (Taiwan Standard with Taiwan Phrases, s2twp) converter.
 * Mirrors OpenCC's s2twp.json conversion chain:
 *   0. Normalization: CJK_Compatibility_Ideographs
 *   1. Simplified -> Traditional: STPhrases + STPhrases_GeneratedFromRegionalPhrases, fallback STCharacters
 *   2. Taiwan phrases & variants: TWPhrases -> TWVariantsPhrases -> TWVariants */
internal class OpenCCConverter(
    private val normalization: DictTable,
    private val stage1: DictTable,
    private val stage2: DictTable,
) {
    fun convert(text: String): String {
        if (text.isEmpty() || !containsCjk(text)) return text
        val normalized = normalization.apply(text)
        val traditional = stage1.apply(normalized)
        return stage2.apply(traditional)
    }

    internal class DictTable(private val map: HashMap<String, String>, private val maxLen: Int) {
        private val firstChars = BooleanArray(65536).apply {
            for (key in map.keys) if (key.isNotEmpty()) this[key[0].code] = true
        }

        fun apply(input: String): String {
            val n = input.length
            var out: StringBuilder? = null
            var i = 0
            while (i < n) {
                val c = input[i]
                var matchedLen = 0
                var replacement: String? = null
                if (firstChars[c.code]) {
                    val limit = minOf(maxLen, n - i)
                    for (len in limit downTo 1) {
                        val candidate = map[input.substring(i, i + len)]
                        if (candidate != null) {
                            matchedLen = len
                            replacement = candidate
                            break
                        }
                    }
                }
                if (replacement != null) {
                    if (out == null) out = StringBuilder(n).append(input, 0, i)
                    out.append(replacement)
                    i += matchedLen
                } else {
                    val step = if (Character.isHighSurrogate(c) && i + 1 < n && Character.isLowSurrogate(input[i + 1])) 2 else 1
                    out?.append(input, i, i + step)
                    i += step
                }
            }
            return out?.toString() ?: input
        }
    }

    companion object {
        private val NORMALIZATION_FILES = listOf("CJK_Compatibility_Ideographs.txt")
        // Order matters when merging: earlier files take precedence on identical keys (short_circuit).
        private val STAGE1_FILES = listOf(
            "STPhrases.txt",
            "STPhrases_GeneratedFromRegionalPhrases.txt",
            "STCharacters.txt",
        )
        private val STAGE2_FILES = listOf(
            "TWPhrases.txt",
            "TWVariantsPhrases.txt",
            "TWVariants.txt",
        )

        fun fromAssets(assets: AssetManager, dir: String = "opencc"): OpenCCConverter =
            load { name -> assets.open("$dir/$name") }

        fun fromDirectory(dir: File): OpenCCConverter =
            load { name -> File(dir, name).inputStream() }

        private fun load(open: (String) -> InputStream): OpenCCConverter = OpenCCConverter(
            normalization = loadTable(NORMALIZATION_FILES, open),
            stage1 = loadTable(STAGE1_FILES, open),
            stage2 = loadTable(STAGE2_FILES, open),
        )

        private fun loadTable(files: List<String>, open: (String) -> InputStream): DictTable {
            val map = HashMap<String, String>(if (files.size > 1 && "STPhrases.txt" in files) 65536 else 4096)
            var maxLen = 1
            for (name in files) {
                open(name).use { stream ->
                    BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            val tab = line.indexOf('\t')
                            if (tab <= 0) continue
                            val key = line.substring(0, tab)
                            if (key in map) continue
                            val valueField = line.substring(tab + 1)
                            val space = valueField.indexOf(' ')
                            val value = if (space >= 0) valueField.substring(0, space) else valueField
                            if (value.isEmpty()) continue
                            map[key] = value
                            if (key.length > maxLen) maxLen = key.length
                        }
                    }
                }
            }
            return DictTable(map, maxLen)
        }

        private fun containsCjk(text: String): Boolean {
            for (i in text.indices) {
                val code = text[i].code
                if (code in 0x3400..0x9FFF || code in 0xF900..0xFAFF) return true
                if (Character.isHighSurrogate(text[i]) && i + 1 < text.length && Character.isLowSurrogate(text[i + 1])) {
                    val cp = Character.toCodePoint(text[i], text[i + 1])
                    if (cp in 0x20000..0x3FFFF) return true
                }
            }
            return false
        }
    }
}

/** Shared process-wide OpenCC s2twp instance, loaded lazily on the transcription thread. */
internal object OpenCC {
    @Volatile private var instance: OpenCCConverter? = null

    fun ensureLoaded(context: Context) {
        if (instance != null) return
        synchronized(this) {
            if (instance == null) {
                runCatching { instance = OpenCCConverter.fromAssets(context.applicationContext.assets) }
            }
        }
    }

    /** For JVM unit tests that load dictionaries from disk rather than Android's AssetManager. */
    internal fun installForTest(converter: OpenCCConverter?) {
        instance = converter
    }

    fun convert(text: String): String = instance?.convert(text) ?: text
}
