package ly.anoma.hex.speech

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import kotlin.io.path.createTempDirectory

class QwenChineseAndOpenCCTest {
    @After fun clearOpenCC() {
        OpenCC.installForTest(null)
    }

    private fun chineseOptions(
        style: Style = Style.Polished,
        qwenChinese: Boolean = true,
        traditionalChinese: Boolean = true,
        translate: Boolean = false,
        candidates: List<DictationLanguage> = emptyList(),
        vocabulary: List<String> = emptyList(),
        replacements: List<WordReplacement> = emptyList(),
    ) = SpeechOptions(
        style = style,
        spoken = DictationLanguage.Chinese,
        clean = true,
        translate = translate,
        vocabulary = vocabulary,
        replacements = replacements,
        candidates = candidates,
        qwenChinese = qwenChinese,
        traditionalChinese = traditionalChinese,
    )

    @Test fun chineseRoutesToQwenIncludingBilingualAutomatic() {
        assertEquals(Engine.QwenChinese, engineFor(chineseOptions()))
        assertEquals(
            Engine.QwenChinese,
            engineFor(chineseOptions(candidates = listOf(DictationLanguage.Chinese, DictationLanguage.English))),
        )
        assertEquals(Engine.Standard, engineFor(chineseOptions(qwenChinese = false)))
        assertEquals(Engine.Standard, engineFor(chineseOptions(translate = true)))
        // Non-Chinese keeps existing routing untouched.
        assertEquals(
            Engine.English,
            engineFor(SpeechOptions(Style.Polished, DictationLanguage.English, clean = false, translate = false, fastEnglish = true, qwenChinese = true)),
        )
        assertEquals(
            Engine.Standard,
            engineFor(SpeechOptions(Style.Polished, DictationLanguage.Spanish, clean = false, translate = false, fastEnglish = true, qwenChinese = true)),
        )
    }

    @Test fun qwenTranscribeSuccessAndFallbacks() {
        val pcm = ShortArray(16_000)
        var standardCalls = 0
        val ok = transcribe(
            Engine.QwenChinese,
            pcm,
            pcm.size,
            abandoned = { false },
            english = { _, _ -> error("English engine should not run for Chinese") },
            standard = { _, _ -> standardCalls++; "whisper fallback" },
            qwen = { _, _ -> EnglishResult.Text("我们明天开会") },
        )
        assertEquals(Decoded("我们明天开会", RanOn.Qwen), ok)
        assertEquals(0, standardCalls)

        val noFile = transcribe(
            Engine.QwenChinese,
            pcm,
            pcm.size,
            abandoned = { false },
            english = { _, _ -> error("unused") },
            standard = { _, _ -> standardCalls++; "whisper fallback" },
            qwen = { _, _ -> EnglishResult.Unavailable(Unready.NoFile) },
        )
        assertEquals(Decoded("whisper fallback", RanOn.NoFile), noFile)
        assertEquals(1, standardCalls)

        val lowMem = transcribe(
            Engine.QwenChinese,
            pcm,
            pcm.size,
            abandoned = { false },
            english = { _, _ -> error("unused") },
            standard = { _, _ -> standardCalls++; "whisper fallback" },
            qwen = { _, _ -> EnglishResult.Unavailable(Unready.LowMemory) },
        )
        assertEquals(Decoded("whisper fallback", RanOn.LowMemory), lowMem)
        assertTrue(lowMem.lowMemory)

        val abandoned = transcribe(
            Engine.QwenChinese,
            pcm,
            pcm.size,
            abandoned = { true },
            english = { _, _ -> error("unused") },
            standard = { _, _ -> standardCalls++; "whisper fallback" },
            qwen = { _, _ -> EnglishResult.Failed },
        )
        assertEquals(Decoded(null, RanOn.Qwen), abandoned)
        assertEquals(2, standardCalls)
    }

    @Test fun qwenModelStoresCheckSizeHashAndDeletePreviousOnSwitch() {
        assertEquals(850, ModelStore.qwen06B.megabytes)
        assertEquals(1320, ModelStore.qwen17B.megabytes)
        assertEquals(QwenModel.Small06B, QwenModel.matching(null))
        assertEquals(QwenModel.Small06B, QwenModel.matching("0.6b"))
        assertEquals(QwenModel.Large17B, QwenModel.matching("1.7b"))

        val dir = createTempDirectory().toFile()
        val f06 = File(dir, ModelStore.qwen06B.fileName)
        RandomAccessFile(f06, "rw").use { it.setLength(850_423_456L) }
        assertNotNull(ModelStore.qwen06B.installedIn(dir))
        assertEquals(null, ModelStore.qwen06B.verifiedIn(dir))
        assertFalse(f06.exists())
        assertEquals(ModelStore.State.Available, ModelStore.qwen06B.state.value)

        // Switching to 1.7B deletes 0.6B and legacy qwen files while preserving 1.7B and non-Qwen files.
        val old06 = File(dir, ModelStore.qwen06B.fileName).apply { writeText("old06") }
        val legacy = File(dir, "qwen3-asr-0.6b-q4_k_m-legacy.gguf").apply { writeText("legacy") }
        val keep17 = File(dir, ModelStore.qwen17B.fileName).apply { writeText("keep17") }
        val whisper = File(dir, ModelStore.small.fileName).apply { writeText("whisper") }

        ModelStore.deleteOtherQwenModelsIn(dir, keep = QwenModel.Large17B)

        assertFalse(old06.exists())
        assertFalse(legacy.exists())
        assertTrue(keep17.exists())
        assertTrue(whisper.exists())

        // Switching back to 0.6B deletes 1.7B.
        ModelStore.deleteOtherQwenModelsIn(dir, keep = QwenModel.Small06B)
        assertFalse(keep17.exists())
        assertTrue(whisper.exists())
    }

    @Test fun openCCMatchesReferenceS2twp() {
        val converter = OpenCCConverter.fromDirectory(File("src/main/assets/opencc"))
        val cases = listOf(
            "软件开发需要良好的硬件、内存和技术支持" to "軟體開發需要良好的硬體、記憶體和技術支援",
            "把鼠标移动到显示器右上角点击文件夹里的文件" to "把滑鼠移動到顯示器右上角點選資料夾裡的檔案",
            "我们在服务器上部署了数据库和视频音频流服务" to "我們在伺服器上部署了資料庫和影片音訊流服務",
            "默认情况下这个操作系统会在后台优化网络和芯片性能" to "預設情況下這個作業系統會在後臺最佳化網路和晶片效能",
            "我头发很长，突然发现里面有很多问题" to "我頭髮很長，突然發現裡面有很多問題",
            "皇后坐在后面吃面条和方便面" to "皇后坐在後面吃麵條和泡麵",
            "把桌子擦干净再去干活" to "把桌子擦乾淨再去幹活",
            "用Python写脚本在Android手机上跑Qwen模型，然后把代码push到GitHub" to "用Python寫指令碼在Android手機上跑Qwen模型，然後把程式碼push到GitHub",
            "为什么联系信息的质量这么重要" to "為什麼聯絡資訊的質量這麼重要",
            "打印机的驱动程序需要重新安装" to "印表機的驅動程式需要重新安裝",
            "我的笔记本电脑连上了蓝牙键盘和麦克风" to "我的筆記型電腦連上了藍牙鍵盤和麥克風",
        )
        for ((input, expected) in cases) {
            assertEquals("Mismatch for: $input", expected, converter.convert(input))
        }
        // Pure ASCII passes straight through untouched.
        assertEquals("Hello Android Qwen3-ASR 0.6B!", converter.convert("Hello Android Qwen3-ASR 0.6B!"))
    }

    @Test fun spokenTextConvertsChineseAcrossAllStylesAndRespectsToggle() {
        OpenCC.installForTest(OpenCCConverter.fromDirectory(File("src/main/assets/opencc")))

        assertEquals(
            "軟體開發需要良好的記憶體和技術支援。",
            SpokenText.format("软件开发需要良好的内存和技术支持", chineseOptions(style = Style.Polished)),
        )
        assertEquals(
            "軟體開發需要良好的記憶體和技術支援",
            SpokenText.format("软件开发需要良好的内存和技术支持。", chineseOptions(style = Style.Casual)),
        )
        assertEquals(
            "軟體開發需要良好的記憶體和技術支援",
            SpokenText.format("软件开发需要良好的内存和技术支持", chineseOptions(style = Style.Verbatim)),
        )
        assertEquals(
            "软件开发需要良好的内存和技术支持。",
            SpokenText.format("软件开发需要良好的内存和技术支持", chineseOptions(style = Style.Polished, traditionalChinese = false)),
        )
        // Word replacements run after OpenCC, so Traditional Chinese and English terms apply cleanly.
        assertEquals(
            "用 iPhone 寫程式。",
            SpokenText.format(
                "用 iphone 写程序",
                chineseOptions(
                    style = Style.Polished,
                    replacements = listOf(WordReplacement("iphone", "iPhone")),
                ),
            ),
        )
    }
}
