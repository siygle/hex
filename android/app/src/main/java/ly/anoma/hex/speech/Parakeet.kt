package ly.anoma.hex.speech

/** transcribe.cpp native session in libhexenglish.so, supporting Parakeet TDT-CTC 110M (English) and
 * Qwen3-ASR 0.6B (Chinese). Loaded the first time either engine is used. */
internal object Parakeet {
    init { System.loadLibrary("hexenglish") }
    /** A session, or 0 when it failed ([outOfMemory] says whether memory was why). */
    external fun load(file: String, threads: Int): Long
    external fun outOfMemory(): Boolean
    external fun free(handle: Long)
    /** UTF-8 transcript (plus one "start\tend\tword" line per word when [wordTimestamps] is true), or null when it
     * failed or [abort] stopped it. [vocabulary] is the person's own words, in order; [language] is an optional BCP-47
     * hint (e.g. "zh") or null for auto-detection. */
    external fun decode(handle: Long, pcm: ShortArray, count: Int, vocabulary: Array<String>?,
                        language: String?, wordTimestamps: Boolean, job: Long): ByteArray?
    external fun abort(job: Long)
}
