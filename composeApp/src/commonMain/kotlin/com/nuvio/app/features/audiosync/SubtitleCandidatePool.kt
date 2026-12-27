package com.nuvio.app.features.audiosync

import com.nuvio.app.features.audiosync.asr.AnchorFit
import com.nuvio.app.features.audiosync.asr.HeardWord
import com.nuvio.app.features.audiosync.asr.WordAnchorMatcher
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * The other subtitles in the chosen subtitle's language, tested against the same audio evidence so
 * a file that fits the audio can replace one that never will (another cut, another frame rate, a
 * badly timed rip).
 *
 * Cheapest checks first:
 * 1. on arrival, copies of the chosen file or of each other (same timing) are dropped, and so are
 *    files whose length cannot fit the video at any common frame rate;
 * 2. every [update] scores a few remaining files in turn against one shared transform of the
 *    detected speech; an inconclusive score keeps the file eligible for later evidence;
 * 3. once recognised words pin an English reference to the audio, the files are aligned to that
 *    pinned reference, which settles translated files without waiting for more audio.
 * A file wins when it meets the same confirmation rules as a normal lock. The caller only asks while
 * the chosen subtitle's own tracker has not locked; when the pinned reference shows the chosen
 * subtitle fits, the search stops.
 *
 * [addCandidate] and [addReference] may be called from any thread; [update] from one thread.
 */
internal class SubtitleCandidatePool(
    private val target: SubtitleSpeechTrack,
    private val log: (String) -> Unit = {},
) {
    /** [chosen]: the mapping is for the chosen subtitle itself (it fits; no switch needed). */
    class Winner(val key: String, val model: SubtitleSyncModel, val method: String, val chosen: Boolean = false)

    private class Candidate(val key: String, val track: SubtitleSpeechTrack) {
        /** Frame-rate ratios that fit the video's length; null until the length is known. */
        var scales: DoubleArray? = null
        var lastJointFrames = 0
    }

    private class Reference(val key: String, val track: SubtitleSpeechTrack, val matcher: WordAnchorMatcher)

    private val lock = SynchronizedObject()
    private val active = ArrayList<Candidate>()
    private val references = ArrayList<Reference>()
    private val fingerprints = hashSetOf(fingerprint(target))
    private var arrived = 0
    private var ruledOut = 0
    private var dirty = false

    /** The chosen subtitle already fits; nothing left to do. */
    @Volatile
    var finished = false
        private set

    @Volatile
    var mediaDurationMs = 0L

    private var lastUpdateAtMs: Long? = null
    private var lastVersion = -1L
    private var lastWordCount = -1
    private var lastPin: String? = null
    private var cursor = 0
    private var scoredInPass = 0

    /** Short progress line, e.g. "testing 4 · 7 ruled out". */
    val summary: String
        get() = synchronized(lock) {
            when {
                arrived == 0 -> ""
                active.isEmpty() -> "none of $arrived fit the audio"
                else -> "testing ${active.size}" + if (ruledOut > 0) " · $ruledOut ruled out" else ""
            }
        }

    /** Adds an alternative subtitle file; false when it was a copy or obviously unusable. */
    fun addCandidate(key: String, cues: List<Triple<Long, Long, String>>): Boolean {
        val track = SubtitleSpeechTrack.fromCues(cues)
        synchronized(lock) {
            if (finished) return false
            arrived++
            val accepted = track.size >= MIN_CUES && fingerprints.add(fingerprint(track))
            if (!accepted) {
                ruledOut++
                return false
            }
            active += Candidate(key, track)
            dirty = true
        }
        return true
    }

    /** Adds an English subtitle that recognised words can be matched against. */
    fun addReference(key: String, cues: List<Triple<Long, Long, String>>) {
        val reference = Reference(key, SubtitleSpeechTrack.fromCues(cues), WordAnchorMatcher(cues))
        if (reference.matcher.isEmpty) return
        synchronized(lock) {
            if (references.none { it.key == key }) {
                references += reference
                dirty = true
            }
        }
    }

    /** True when [update] still has candidates or new evidence to score. */
    fun hasPendingWork(timelineVersion: Long, wordCount: Int): Boolean {
        if (finished) return false
        return synchronized(lock) {
            active.isNotEmpty() && (
                timelineVersion != lastVersion ||
                    wordCount != lastWordCount ||
                    dirty ||
                    scoredInPass < active.size
                )
        }
    }

    /**
     * Scores the candidates on the evidence so far. Returns a candidate that is confirmed to fit the
     * audio, or null. [words] are the recognised words, when recognition runs.
     */
    fun update(timeline: SpeechTimeline, words: List<HeardWord>?, nowMs: Long): Winner? {
        if (finished) return null
        val version = timeline.version
        val wordCount = words?.size ?: 0
        if (!hasPendingWork(version, wordCount)) return null
        lastUpdateAtMs?.let { if (nowMs - it < UPDATE_INTERVAL_MS) return null }
        var versionChanged = false
        var newWords = false
        var wasDirty = false
        val candidates = synchronized(lock) {
            applyShapeCheck()
            val list = active.toList()
            if (list.isEmpty()) return null
            versionChanged = version != lastVersion
            newWords = wordCount != lastWordCount
            wasDirty = dirty
            dirty = false
            lastVersion = version
            lastWordCount = wordCount
            if (versionChanged || wasDirty) scoredInPass = 0
            list
        }
        lastUpdateAtMs = nowMs
        if ((newWords || wasDirty) && !words.isNullOrEmpty()) {
            fromRecognition(words, candidates)?.let { return it }
            if (finished) return null
        }
        return fromSpeech(timeline, candidates)
    }

    /** Drops files that cannot span the video at any common frame rate, once its length is known. */
    private fun applyShapeCheck() {
        val durationMs = mediaDurationMs
        if (durationMs <= 0) return
        val iterator = active.iterator()
        while (iterator.hasNext()) {
            val candidate = iterator.next()
            if (candidate.scales != null) continue
            val lastEndMs = candidate.track.endsMs.max()
            val scales = SubtitleAudioAligner.CANDIDATE_SCALES.filter { scale ->
                val mappedEndMs = lastEndMs * scale
                mappedEndMs <= durationMs + AudioSyncTracker.MAX_SHIFT_MS &&
                    mappedEndMs >= durationMs * MIN_LENGTH_COVERAGE
            }.toDoubleArray()
            if (scales.isEmpty()) {
                iterator.remove()
                ruledOut++
                log("candidate ${candidate.key} ruled out: ends at ${lastEndMs / 1_000}s, video ${durationMs / 1_000}s")
            } else {
                candidate.scales = scales
            }
        }
    }

    /**
     * Speech detection: a few candidates per call (in turn) against one transform of the latest
     * detected speech. The chosen file keeps its own tracker. A second file can corroborate an ambiguous offset.
     */
    private fun fromSpeech(timeline: SpeechTimeline, candidates: List<Candidate>): Winner? {
        val segments = timeline.segments(maxFrames = WINDOW_FRAMES)
        val knownFrames = segments.sumOf { it.knownFrames }
        if (knownFrames < MIN_SCORING_FRAMES) {
            synchronized(lock) { scoredInPass = candidates.size }
            return null
        }
        val speech = SubtitleAudioAligner.prepare(
            segments = segments,
            minShiftMs = -AudioSyncTracker.MAX_SHIFT_MS,
            maxShiftMs = AudioSyncTracker.MAX_SHIFT_MS,
        ) ?: run {
            synchronized(lock) { scoredInPass = candidates.size }
            return null
        }

        var best: Pair<Candidate, SubtitleAudioAligner.Estimate>? = null
        val batch = List(minOf(BATCH_SIZE, candidates.size)) { candidates[(cursor + it) % candidates.size] }
        cursor = (cursor + batch.size) % candidates.size
        synchronized(lock) { scoredInPass += batch.size }
        val inconclusive = ArrayList<Candidate>()
        for (candidate in batch) {
            val scales = candidate.scales ?: SubtitleAudioAligner.CANDIDATE_SCALES
            val estimate = speech.estimate(candidate.track, scales)
            if (estimate != null && AudioSyncTracker.isLockable(
                    estimate, segments, knownFrames, candidate.track,
                    AudioSyncTracker.rivalRate(speech, candidate.track, estimate, scales),
                )
            ) {
                // A switch is final. Ask for support from line starts before acting
                // on weak coverage or a small rate change early in the search.
                val smallDrift = estimate.scale != 1.0 && AudioSyncTracker.isStandardRate(estimate.scale)
                val weakShift = estimate.scale == 1.0 && abs(estimate.shiftMs) > AudioSyncTracker.HALF_AGREEMENT_MS &&
                    estimate.peak < 0.65
                if (knownFrames < AudioSyncTracker.START_MIN_KNOWN_FRAMES && (smallDrift || weakShift)) {
                    val support = AudioSyncTracker.startSupport(
                        SubtitleAudioAligner.smoothStarts(segments), candidate.track, estimate.scale, estimate.shiftMs,
                    )
                    // A tiny drift can imitate a constant offset in one scene.
                    if (smallDrift && support.strongScenes < 3) continue
                    if (weakShift && support.scenes < 2 && support.score < 2.5) continue
                }
                if (best == null || estimate.prominence > best.second.prominence) best = candidate to estimate
            } else if (estimate != null && segments.size >= 2 &&
                AudioSyncTracker.jointSearchDue(estimate, knownFrames, candidate.lastJointFrames)
            ) {
                inconclusive += candidate
            }
            // VAD is probabilistic. Music, sparse dialogue, or a different opening can make a
            // correct file look weak now; a later sampled scene may confirm it. Keep every
            // inconclusive candidate and rotate through the bounded batch on future updates.
        }
        best?.let { (candidate, estimate) ->
            log("candidate ${candidate.key} locked by speech detection: $estimate")
            return win(candidate, estimate.scale, estimate.shiftMs, "speech detection")
        }
        // A switch needs a wider lead than keeping the viewer's selected file.
        if (inconclusive.isEmpty()) return null
        val starts = AudioSyncTracker.prepareJointStarts(segments) ?: return null
        val alternatives = ArrayList<Pair<Candidate, SubtitleAudioAligner.JointMatch>>()
        var rescue: Pair<Candidate, SubtitleAudioAligner.JointMatch>? = null
        for (candidate in inconclusive) {
            candidate.lastJointFrames = knownFrames
            val fit = AudioSyncTracker.jointLock(speech, starts, candidate.track)
            // Score both rankings while this file's onset correlations are still cached.
            if (rescue == null) {
                val alternative = speech.jointMatch(candidate.track, starts, preferCommon = true)
                if (alternative != null && candidate.scales?.none { it == alternative.scale } != true) {
                    alternatives += candidate to alternative
                }
            }
            if (fit == null || fit.margin < 0.07 || candidate.scales?.none { it == fit.scale } == true) continue
            if (rescue == null || fit.margin > rescue.second.margin) rescue = candidate to fit
        }
        rescue?.let { (candidate, fit) ->
            val timing = speech.jointEstimate(candidate.track, fit) ?: return null
            return win(candidate, timing.scale, timing.shiftMs, "speech and line starts")
        }
        if (alternatives.isEmpty()) return null
        return corroboratedTiming(speech, starts, alternatives)
    }

    private fun corroboratedTiming(
        speech: SubtitleAudioAligner.PreparedSpeech,
        starts: SubtitleAudioAligner.JointStarts,
        alternatives: List<Pair<Candidate, SubtitleAudioAligner.JointMatch>>,
    ): Winner? {
        val preferred = speech.jointMatch(target, starts, preferCommon = true) ?: return null
        val selected = speech.jointMatch(target, starts) ?: return null
        val primary = speech.estimate(target) ?: return null
        // Keep the selected file when overlap and line starts place it together
        // and a second file independently maps to the same dialogue pattern.
        val coherent = abs(selected.shiftMs) in AudioSyncTracker.NEAR_SHIFT_MS..MAX_INTERIOR_SHIFT_MS &&
            primary.scale == selected.scale &&
            abs(primary.shiftMs - selected.shiftMs) < AudioSyncTracker.HALF_AGREEMENT_MS &&
            selected.overlap >= 0.5 && selected.onset >= 0.14 && primary.cueCount >= 12
        var paired: Pair<Candidate, SubtitleAudioAligner.JointMatch>? = null
        for ((candidate, fit) in alternatives) {
            if (abs(fit.shiftMs) > MAX_INTERIOR_SHIFT_MS) continue
            // Different frame rates provide a cross-check on ambiguous nearby offsets.
            // Require agreement over the film as well as starts in separate scenes.
            if (preferred.scale != fit.scale && abs(preferred.shiftMs) <= AudioSyncTracker.NEAR_SHIFT_MS &&
                abs(fit.shiftMs) <= AudioSyncTracker.NEAR_SHIFT_MS &&
                minOf(preferred.overlap, fit.overlap) >= 0.7 && minOf(preferred.onset, fit.onset) >= 0.15 &&
                agreement(target, preferred, candidate.track, fit) >= 0.7
            ) {
                val support = AudioSyncTracker.startSupport(starts.rises, target, preferred.scale, preferred.shiftMs)
                if (support.scenes >= 3 && support.hits >= 8 && support.score >= 3.0) {
                    val timing = speech.jointEstimate(target, preferred, allowWeakerOverlap = true) ?: continue
                    return confirmChosen(timing)
                }
            }
            // Two copies with the same timing can both match the same unrelated scene.
            val sameTiming = selected.scale == fit.scale &&
                abs(selected.shiftMs - fit.shiftMs) <= AudioSyncTracker.HALF_AGREEMENT_MS
            if (coherent && !sameTiming && fit.onset >= 0.15 && fit.overlap > 0.4 &&
                abs(fit.shiftMs) > AudioSyncTracker.NEAR_SHIFT_MS && abs(fit.shiftMs - selected.shiftMs) < 10_000 &&
                agreement(target, selected, candidate.track, fit) > 0.40
            ) {
                return confirmChosen(primary)
            }
            if (fit.overlap < 0.4 || fit.familyMargin < 0.04 || fit.margin < 0.01 || fit.overlapLoss > 0.04) continue
            val support = AudioSyncTracker.startSupport(starts.rises, candidate.track, fit.scale, fit.shiftMs)
            if (support.scenes < 2 || support.hits < 6 || support.cues < 12) continue
            val clear = fit.overlap >= 0.6 && fit.familyMargin >= 0.08 && fit.margin >= 0.05 &&
                fit.onset >= 0.18 && support.score >= 3.5 && support.hits >= 8
            val correlation = agreement(target, preferred, candidate.track, fit)
            // Two versions with essentially the same timing add little evidence.
            // Leave the selected file to its tracker instead of switching on a tie.
            if (preferred.scale == fit.scale && correlation >= 0.85 &&
                abs(preferred.shiftMs - fit.shiftMs) <= AudioSyncTracker.HALF_AGREEMENT_MS
            ) continue
            val corroborated = preferred.overlap >= 0.4 && correlation >= 0.5 &&
                abs(fit.shiftMs) <= AudioSyncTracker.NEAR_SHIFT_MS && fit.familyMargin >= 0.06
            if (!clear && !corroborated) continue
            if (paired == null || fit.margin > paired.second.margin) paired = candidate to fit
        }
        val (candidate, fit) = paired ?: return null
        val timing = speech.jointEstimate(candidate.track, fit, allowWeakerOverlap = true) ?: return null
        return win(candidate, timing.scale, timing.shiftMs, "corroborated speech")
    }

    private fun confirmChosen(timing: SubtitleAudioAligner.Estimate): Winner {
        val model = SubtitleSyncModel(listOf(SubtitleSyncSegment(0L, timing.scale, timing.shiftMs)))
        finish("the chosen subtitle agrees with independent speech timing")
        return Winner("", model, "speech agreement", chosen = true)
    }

    // Pearson correlation of projected dialogue coverage over the common duration.
    // Sweep the sorted starts, merging overlapping cues without rendering either film.
    internal fun agreement(
        a: SubtitleSpeechTrack,
        first: SubtitleAudioAligner.JointMatch,
        b: SubtitleSpeechTrack,
        second: SubtitleAudioAligner.JointMatch,
    ): Double {
        if (a.size == 0 || b.size == 0) return 0.0
        val end = minOf(
            a.endsMs.max() * first.scale + first.shiftMs,
            b.endsMs.max() * second.scale + second.shiftMs,
        )
        if (end < 60_000.0) return 0.0
        var x = 0.0
        var y = 0.0
        var xy = 0.0
        var i = 0
        var j = 0
        var t = 0.0
        var endA = 0.0
        var endB = 0.0
        while (t < end) {
            while (i < a.size && a.startsMs[i] * first.scale + first.shiftMs <= t) {
                endA = maxOf(endA, a.endsMs[i++] * first.scale + first.shiftMs)
            }
            while (j < b.size && b.startsMs[j] * second.scale + second.shiftMs <= t) {
                endB = maxOf(endB, b.endsMs[j++] * second.scale + second.shiftMs)
            }
            val nextA = if (i < a.size) a.startsMs[i] * first.scale + first.shiftMs else end
            val nextB = if (j < b.size) b.startsMs[j] * second.scale + second.shiftMs else end
            val next = minOf(end, nextA, nextB)
            val u = (minOf(endA, next) - t).coerceAtLeast(0.0)
            val v = (minOf(endB, next) - t).coerceAtLeast(0.0)
            x += u
            y += v
            xy += minOf(u, v)
            t = next
        }
        val norm = kotlin.math.sqrt(x * (end - x) * y * (end - y))
        return if (norm > 0) (end * xy - x * y) / norm else 0.0
    }

    /**
     * Speech recognition: the English reference the heard words agree on is placed on the video's
     * timeline, and each candidate is aligned to it like one subtitle file to another.
     */
    private fun fromRecognition(words: List<HeardWord>, candidates: List<Candidate>): Winner? {
        val refs = synchronized(lock) { references.toList() }
        var pinned: Pair<Reference, AnchorFit>? = null
        for (reference in refs) {
            val fit = reference.matcher.fit(words) ?: continue
            // Placing the reference on the timeline needs its frame rate, known only from a long
            // span of words (or once the words chose another rate).
            if (!fit.isConfident || (fit.scale == 1.0 && fit.spanSec < RATE_SPAN_SEC)) continue
            if (pinned == null || fit.score > pinned.second.score) pinned = reference to fit
        }
        val (reference, fit) = pinned ?: return null
        val pin = "${reference.key}|${fit.scale}|${(fit.shiftSec * 10).roundToInt()}|${candidates.size}"
        if (pin == lastPin) return null
        lastPin = pin

        // The reference's lines on the video's timeline stand in for detected speech.
        val frameMs = SpeechTimeline.FRAME_DURATION_MS
        val centreSec = words[words.size / 2].timeSec
        val from = ((centreSec * 1_000 - PINNED_WINDOW_MS / 2).coerceAtLeast(0.0) / frameMs).toInt()
        val to = from + (PINNED_WINDOW_MS / frameMs).toInt()
        val shiftFrames = (fit.shiftSec * 1_000 / frameMs).roundToInt()
        val coverage = reference.track.render(from - shiftFrames, to - shiftFrames, fit.scale)
        val probabilities = FloatArray(coverage.size) { coverage[it].toFloat() }
        val pinnedSpeech = SubtitleAudioAligner.prepare(
            probabilities = probabilities,
            fromFrame = from,
            minShiftMs = -AudioSyncTracker.MAX_SHIFT_MS,
            maxShiftMs = AudioSyncTracker.MAX_SHIFT_MS,
            detectorBiasMs = 0.0,
        ) ?: return null

        fun fits(track: SubtitleSpeechTrack, scales: DoubleArray): SubtitleAudioAligner.Estimate? =
            pinnedSpeech.estimate(track, scales)?.takeIf {
                !it.atSearchEdge && it.peak >= PINNED_MIN_PEAK && it.prominence >= PINNED_MIN_PROMINENCE &&
                    it.cueCount >= MIN_CUES
            }
        // The subtitle's own rate first, and never a 0.1% stretch: over the window it moves lines by
        // barely a second, so it can split the difference of a scene the release adds and then drift
        // for the rest of the film. A real 0.1% rate is left to recognition across the whole film.
        (fits(target, doubleArrayOf(1.0)) ?: fits(target, measurableScales(null)))?.let { estimate ->
            // The chosen subtitle lines up with the reference where the words were heard, even if
            // the two files differ elsewhere (so no whole-file bridge was found): sync it with that.
            finish("the chosen subtitle matches the recognised reference: $estimate")
            val model = SubtitleSyncModel(listOf(SubtitleSyncSegment(0L, estimate.scale, estimate.shiftMs)))
            return Winner("", model, "speech recognition", chosen = true)
        }
        var best: Pair<Candidate, SubtitleAudioAligner.Estimate>? = null
        for (candidate in candidates) {
            val estimate = fits(candidate.track, measurableScales(candidate.scales)) ?: continue
            if (best == null || estimate.peak > best.second.peak) best = candidate to estimate
        }
        val (candidate, estimate) = best ?: return null
        log("candidate ${candidate.key} locked through reference ${reference.key}: fit=$fit $estimate")
        return win(candidate, estimate.scale, estimate.shiftMs, "speech recognition")
    }

    /** The unstretched rate and the frame-rate conversions large enough to show within the window. */
    private fun measurableScales(scales: DoubleArray?): DoubleArray =
        (scales ?: SubtitleAudioAligner.CANDIDATE_SCALES)
            .filter { it == 1.0 || abs(it - 1.0) > MIN_PINNED_STRETCH }.toDoubleArray()

    private fun win(candidate: Candidate, scale: Double, shiftMs: Double, method: String): Winner {
        finished = true
        return Winner(candidate.key, SubtitleSyncModel(listOf(SubtitleSyncSegment(0L, scale, shiftMs))), method)
    }

    private fun finish(reason: String) {
        finished = true
        log("candidate search stopped: $reason")
    }

    companion object {
        private const val MIN_CUES = 20
        private const val UPDATE_INTERVAL_MS = 8_000L
        private val FRAMES_PER_SECOND = 1_000.0 / SpeechTimeline.FRAME_DURATION_MS
        private val MIN_SCORING_FRAMES = (60 * FRAMES_PER_SECOND).toInt()

        /** Known audio candidates are scored on; enough to confirm a lock, half the tracker's cost. */
        private val WINDOW_FRAMES = (10 * 60 * FRAMES_PER_SECOND).toInt()

        /** Candidates scored per call, so the cost per call stays flat however many there are. */
        private const val MAX_INTERIOR_SHIFT_MS = AudioSyncTracker.MAX_SHIFT_MS - SubtitleAudioAligner.EDGE_MARGIN_MS
        private const val BATCH_SIZE = 4

        /** A file for this video covers at least this share of it (end credits have no dialogue). */
        private const val MIN_LENGTH_COVERAGE = 0.5
        private const val PINNED_WINDOW_MS = 20 * 60_000.0
        private const val RATE_SPAN_SEC = 180.0
        private const val PINNED_MIN_PEAK = 0.35
        private const val PINNED_MIN_PROMINENCE = 0.15
        private const val MIN_PINNED_STRETCH = 0.01

        /** Identical timing, whatever the text or encoding, means the same file. */
        private fun fingerprint(track: SubtitleSpeechTrack): Long {
            var hash = track.size.toLong()
            for (i in 0 until track.size) hash = hash * 31 + track.startsMs[i] / 100
            return hash
        }

        private val bibliographic = mapOf(
            "alb" to "sqi", "arm" to "hye", "baq" to "eus", "bur" to "mya", "chi" to "zho", "cze" to "ces",
            "dut" to "nld", "fre" to "fra", "geo" to "kat", "ger" to "deu", "gre" to "ell", "ice" to "isl",
            "mac" to "mkd", "mao" to "mri", "may" to "msa", "per" to "fas", "rum" to "ron", "mol" to "ron",
            "slo" to "slk", "tib" to "bod", "wel" to "cym", "scc" to "srp", "scr" to "hrv",
        )

        /** Subtitle site codes that name a regional variant. */
        private val variantCodes = mapOf(
            "pob" to "por-BR", "pb" to "por-BR",
            "spl" to "spa-419", "ea" to "spa-419", "spn" to "spa", "sp" to "spa",
            "zht" to "zho-Hant", "zhs" to "zho",
        )
        private val brazilian = setOf("br", "bra", "brazil", "brasil", "brazilian", "brasileiro")
        private val europeanPortuguese = setOf("pt", "prt", "portugal", "european", "europeu", "iberian")
        private val latinAmerican = setOf("419", "la", "lat", "latam", "latin", "latino", "latinoamericano", "mx")
        private val castilian = setOf("es", "esp", "spain", "castilian", "castellano")
        private val traditionalChinese = setOf("hant", "tw", "hk", "mo", "taiwan", "hong", "traditional", "cht")
        private val simplifiedChinese = setOf("hans", "cn", "simplified")
        private val unknownLanguages = setOf("unknown", "und", "mul", "zxx", "mis")

        // A subtitle's display name is weaker evidence than its language field (a film title can
        // contain "Brazil"), so only explicit variant tags in the name count.
        private val brazilianLabelTags = listOf(
            "pt-br", "pt_br", "pob", "brazilian", "brasileiro", "brasileira",
            "português brasileiro", "portugues brasileiro", "(br)", "[br]",
        )
        private val europeanLabelTags = listOf(
            "pt-pt", "pt_pt", "portugal", "european portuguese", "português europeu",
            "portugues europeu", "iberian portuguese", "(eu)", "[eu]",
        )
        private val latinAmericanLabelTags = listOf(
            "es-419", "es_419", "latino", "latina", "latinoamericano", "latinoamericana",
            "latam", "latin america", "américa latina", "america latina", "(419)", "[419]",
        )
        private val castilianLabelTags = listOf(
            "es-es", "es_es", "castilian", "castellano", "español de españa", "espanol de espana",
        )
        private val traditionalLabelTags = listOf(
            "zh-hant", "zh-tw", "zh-hk", "traditional chinese", "chinese traditional", "cht",
        )
        private val simplifiedLabelTags = listOf(
            "zh-hans", "zh-cn", "simplified chinese", "chinese simplified", "chs",
        )

        /** A pool language: canonical base plus its declared variant, when one is declared. */
        private class PoolLanguage(val base: String, val variant: String?)

        /**
         * ISO 639-2/T code for a language code or English name ("ro", "rum", "Romanian" -> "ron").
         * Brazilian Portuguese, Latin American Spanish and Traditional Chinese are separate
         * translations and keep a suffix ("pt-BR" -> "por-BR", "es-419" -> "spa-419",
         * "zh-Hant" -> "zho-Hant"). Without a region, these languages count as the European and
         * Simplified variants. [label] is the subtitle's display name, read only for explicit
         * variant tags when the language field itself declares none.
         */
        fun languageKey(language: String?, label: String? = null): String? {
            val parsed = poolLanguage(language, label) ?: return null
            val variant = when (parsed.base) {
                "por" -> "BR".takeIf { parsed.variant == "BR" }
                "spa" -> "419".takeIf { parsed.variant == "419" }
                "zho" -> "Hant".takeIf { parsed.variant == "HANT" }
                else -> null
            }
            return if (variant == null) parsed.base else "${parsed.base}-$variant"
        }

        /**
         * Whether a candidate subtitle may join the chosen subtitle's sync pool: same language,
         * and never a different declared regional variant ("pt-PT" is not a candidate for
         * "pt-BR", "en-GB" is not one for "en-US", "es-ES" is not one for "es-419"). Portuguese,
         * Spanish and Chinese without a region count as their European/Simplified variant, so a
         * generic "pt" file does not enter a "pt-BR" pool either. For other languages a generic
         * file (no region declared) may join any regional pool, since nothing declares it to be
         * the wrong variant; two different declared regions never mix.
         */
        fun samePoolLanguage(
            candidateLanguage: String?,
            candidateLabel: String?,
            chosenLanguage: String?,
            chosenLabel: String?,
        ): Boolean {
            val candidate = poolLanguage(candidateLanguage, candidateLabel) ?: return false
            val chosen = poolLanguage(chosenLanguage, chosenLabel) ?: return false
            if (candidate.base != chosen.base) return false
            val candidateVariant = candidate.variant
            val chosenVariant = chosen.variant
            return candidateVariant == null || chosenVariant == null || candidateVariant == chosenVariant
        }

        private fun poolLanguage(language: String?, label: String?): PoolLanguage? {
            val value = language?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            val words = value.split('-', '_', ' ', '(', ')', ',', '/').filter { it.isNotEmpty() }
            val code = words.firstOrNull() ?: return null
            if (code in unknownLanguages) return null
            val labelText = label?.lowercase().orEmpty()
            variantCodes[code]?.let { key ->
                val base = key.substringBefore('-')
                return PoolLanguage(base, defaultVariant(base, key.substringAfter('-', "").ifEmpty { null }))
            }
            val base = baseLanguageKey(value, code)
            val rest = words.drop(1)
            val variant = when (base) {
                "por" -> variantFromEvidence(
                    declared = rest.any { it in brazilian } || labelText.hasAnyTag(brazilianLabelTags),
                    other = rest.any { it in europeanPortuguese } || labelText.hasAnyTag(europeanLabelTags),
                    declaredVariant = "BR",
                    otherVariant = "PT",
                )
                "spa" -> variantFromEvidence(
                    declared = rest.any { it in latinAmerican } || labelText.hasAnyTag(latinAmericanLabelTags),
                    other = rest.any { it in castilian } || labelText.hasAnyTag(castilianLabelTags),
                    declaredVariant = "419",
                    otherVariant = "ES",
                )
                "zho" -> variantFromEvidence(
                    declared = rest.any { it in traditionalChinese } || labelText.hasAnyTag(traditionalLabelTags),
                    other = rest.any { it in simplifiedChinese } || labelText.hasAnyTag(simplifiedLabelTags),
                    declaredVariant = "HANT",
                    otherVariant = "HANS",
                )
                else -> declaredVariant(rest)
            }
            return PoolLanguage(base, variant)
        }

        /** The variant a generic code counts as, for the languages that have a default one. */
        private fun defaultVariant(base: String, declared: String?): String? = when {
            declared != null -> declared.uppercase()
            base == "por" -> "PT"
            base == "spa" -> "ES"
            base == "zho" -> "HANS"
            else -> null
        }

        /**
         * One side's evidence wins; evidence for both variants is ambiguous and matches neither
         * pool, and no evidence counts as the default ([otherVariant]) translation.
         */
        private fun variantFromEvidence(
            declared: Boolean,
            other: Boolean,
            declaredVariant: String,
            otherVariant: String,
        ): String = when {
            declared && other -> "AMBIGUOUS"
            declared -> declaredVariant
            else -> otherVariant
        }

        /** First script (4 letters) or region (2 letters / 3 digits) subtag, uppercased. */
        private fun declaredVariant(subtags: List<String>): String? =
            subtags.firstOrNull { subtag ->
                (subtag.length == 4 && subtag.all { it.isLetter() }) ||
                    (subtag.length == 2 && subtag.all { it.isLetter() }) ||
                    (subtag.length == 3 && subtag.all { it.isDigit() })
            }?.uppercase()

        private fun String.hasAnyTag(tags: List<String>): Boolean = tags.any { contains(it) }

        private fun baseLanguageKey(value: String, code: String): String {
            bibliographic[code]?.let { return it }
            audioSyncIso3Language(value, code)?.let { iso3 ->
                return bibliographic[iso3] ?: iso3
            }
            return value
        }
    }
}
