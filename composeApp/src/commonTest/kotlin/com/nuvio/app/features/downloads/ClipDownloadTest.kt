package com.nuvio.app.features.downloads

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClipDownloadTest {

    @Test
    fun clipRangeNeedsStartAndAtLeastOneSecond() {
        assertTrue(isValidClipRange(10_000L, 40_000L))
        assertFalse(isValidClipRange(null, 40_000L))
        assertFalse(isValidClipRange(10_000L, null))
        assertFalse(isValidClipRange(40_000L, 10_000L))
        assertFalse(isValidClipRange(10_000L, 10_500L))
        assertFalse(isValidClipRange(-5_000L, 10_000L))
    }

    @Test
    fun clipTimesFormatForLabelsAndFileNames() {
        assertEquals("00:00", formatClipTime(0L))
        assertEquals("12:34", formatClipTime(754_000L))
        assertEquals("1:02:03", formatClipTime(3_723_000L))
        assertEquals("12-34", clipTimeForFileName(754_000L))
    }

    @Test
    fun clipSourceKindByUrl() {
        assertEquals(ClipSourceKind.Hls, clipSourceKind("https://cdn.example/v/master.m3u8?token=x"))
        assertEquals(ClipSourceKind.DirectFile, clipSourceKind("https://cdn.example/movie.mp4"))
        assertEquals(ClipSourceKind.DirectFile, clipSourceKind("https://cdn.example/watch?id=1"))
        assertEquals(ClipSourceKind.DirectFile, clipSourceKind("file:///data/movie.mp4"))
        assertEquals(ClipSourceKind.Unsupported, clipSourceKind("https://cdn.example/manifest.mpd"))
        assertEquals(ClipSourceKind.Unsupported, clipSourceKind("magnet:?xt=urn:btih:abc"))
        assertEquals(ClipSourceKind.Unsupported, clipSourceKind(""))
        assertEquals(ClipSourceKind.Unsupported, clipSourceKind(null))
        assertEquals("ts", clipFileExtension("https://cdn.example/v.m3u8"))
        assertEquals("mp4", clipFileExtension("https://cdn.example/movie.mkv"))
    }

    @Test
    fun masterPlaylistPicksHighestMuxedVariant() {
        val playlist = parseHlsPlaylist(
            """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
            low/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080,AUDIO="aud"
            hi/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720
            mid/index.m3u8
            """.trimIndent(),
        )
        val master = assertIs<HlsPlaylist.Master>(playlist)
        assertEquals(3, master.variants.size)
        // The 1080p variant keeps audio separate; the clip takes 720p muxed.
        assertEquals("mid/index.m3u8", pickHlsVariantForClip(master.variants)?.uri)
    }

    @Test
    fun fullDownloadVariantLargestByDefaultAndPreferredWhenSet() {
        val master = assertIs<HlsPlaylist.Master>(
            parseHlsPlaylist(
                """
                #EXTM3U
                #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
                low/index.m3u8
                #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720
                mid/index.m3u8
                #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080
                hi/index.m3u8
                #EXT-X-STREAM-INF:BANDWIDTH=16000000,RESOLUTION=3840x2160,AUDIO="aud"
                uhd/index.m3u8
                """.trimIndent(),
            ),
        )
        // Manual download of a tapped source: largest muxed variant,
        // never the separate-audio 2160p one.
        assertEquals(
            "hi/index.m3u8",
            pickHlsVariantForDownload(master.variants, preferredHeight = null)?.uri,
        )
        // Batch/Smart preference: smallest variant at or above it.
        assertEquals(
            "mid/index.m3u8",
            pickHlsVariantForDownload(master.variants, preferredHeight = 720)?.uri,
        )
        assertEquals(
            "hi/index.m3u8",
            pickHlsVariantForDownload(master.variants, preferredHeight = 1080)?.uri,
        )
        // Preference above every muxed variant: largest below it.
        assertEquals(
            "hi/index.m3u8",
            pickHlsVariantForDownload(master.variants, preferredHeight = 2160)?.uri,
        )
        // Declared heights are parsed from RESOLUTION.
        assertEquals(1080, master.variants[2].height)
    }

    @Test
    fun fullDownloadVariantWithoutDeclaredHeightsUsesBandwidth() {
        val master = assertIs<HlsPlaylist.Master>(
            parseHlsPlaylist(
                """
                #EXTM3U
                #EXT-X-STREAM-INF:BANDWIDTH=800000
                low/index.m3u8
                #EXT-X-STREAM-INF:BANDWIDTH=5000000
                hi/index.m3u8
                """.trimIndent(),
            ),
        )
        assertEquals(
            "hi/index.m3u8",
            pickHlsVariantForDownload(master.variants, preferredHeight = 720)?.uri,
        )
    }

    @Test
    fun fullDownloadUrlSupport() {
        // HLS is a full download now; DASH and torrent stay out.
        assertTrue("https://cdn.example/v/master.m3u8?token=<redacted>".isSupportedDownloadUrl())
        assertTrue("https://cdn.example/movie.mp4".isSupportedDownloadUrl())
        assertTrue("https://cdn.example/watch?id=1".isSupportedDownloadUrl())
        assertFalse("https://cdn.example/manifest.mpd".isSupportedDownloadUrl())
        assertFalse("magnet:?xt=urn:btih:abc".isSupportedDownloadUrl())
        assertFalse("https://cdn.example/movie.torrent".isSupportedDownloadUrl())
    }

    @Test
    fun mediaPlaylistTotalDuration() {
        val media = assertIs<HlsPlaylist.Media>(
            parseHlsPlaylist(
                """
                #EXTM3U
                #EXTINF:6.0,
                seg0.ts
                #EXTINF:4.5,
                seg1.ts
                #EXT-X-ENDLIST
                """.trimIndent(),
            ),
        )
        assertEquals(10_500L, media.totalDurationMs)
    }

    @Test
    fun masterWithOnlySeparateAudioHasNoClipVariant() {
        val playlist = parseHlsPlaylist(
            """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="pt",URI="audio.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,AUDIO="aud"
            hi/index.m3u8
            """.trimIndent(),
        )
        val master = assertIs<HlsPlaylist.Master>(playlist)
        assertNull(pickHlsVariantForClip(master.variants))
    }

    @Test
    fun separateAudioMasterPlansJoinVideoAndDefaultRendition() {
        // VinTV shape: every variant keeps audio in a separate
        // rendition. The plan takes the best variant plus the DEFAULT
        // audio rendition, ready to mux into one MP4.
        val master = assertIs<HlsPlaylist.Master>(
            parseHlsPlaylist(
                """
                #EXTM3U
                #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="English",LANGUAGE="en",AUTOSELECT=YES,URI="audio-en.m3u8"
                #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Portugues",LANGUAGE="pt",DEFAULT=YES,URI="audio-pt.m3u8"
                #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",NAME="pt",URI="subs.m3u8"
                #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720,CODECS="avc1.640028,mp4a.40.2",AUDIO="aud"
                mid/index.m3u8
                #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080,CODECS="avc1.640028,mp4a.40.2",AUDIO="aud"
                hi/index.m3u8
                """.trimIndent(),
            ),
        )
        assertEquals(2, master.audioRenditions.size)
        val clipPlans = pickHlsPlansForClip(master)
        assertEquals(1, clipPlans.size)
        assertEquals("hi/index.m3u8", clipPlans[0].variant.uri)
        assertEquals("audio-pt.m3u8", clipPlans[0].audioRendition?.uri)
        assertEquals("pt", clipPlans[0].audioRendition?.language)
        assertTrue(clipPlans[0].hasSeparateAudio)

        val downloadPlans = pickHlsPlansForDownload(master, preferredHeight = 720)
        assertEquals("mid/index.m3u8", downloadPlans[0].variant.uri)
        assertEquals("audio-pt.m3u8", downloadPlans[0].audioRendition?.uri)
    }

    @Test
    fun separateAudioPlanFallsBackToBestMuxedVariant() {
        val master = assertIs<HlsPlaylist.Master>(
            parseHlsPlaylist(
                """
                #EXTM3U
                #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="pt",DEFAULT=YES,URI="audio.m3u8"
                #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720
                mid/index.m3u8
                #EXT-X-STREAM-INF:BANDWIDTH=16000000,RESOLUTION=3840x2160,AUDIO="aud"
                uhd/index.m3u8
                """.trimIndent(),
            ),
        )
        // Best quality first (separate audio, joined), muxed 720p as
        // the fallback if the join cannot copy the codec.
        val plans = pickHlsPlansForDownload(master, preferredHeight = null)
        assertEquals(2, plans.size)
        assertEquals("uhd/index.m3u8", plans[0].variant.uri)
        assertTrue(plans[0].hasSeparateAudio)
        assertEquals("mid/index.m3u8", plans[1].variant.uri)
        assertFalse(plans[1].hasSeparateAudio)
        // A 720p preference is met by the muxed variant: no join needed.
        val preferred = pickHlsPlansForDownload(master, preferredHeight = 720)
        assertEquals(1, preferred.size)
        assertEquals("mid/index.m3u8", preferred[0].variant.uri)
    }

    @Test
    fun renditionWithoutUriIsMuxedAndUndeclaredGroupIsUnusable() {
        val master = assertIs<HlsPlaylist.Master>(
            parseHlsPlaylist(
                """
                #EXTM3U
                #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="muxed",NAME="pt",DEFAULT=YES
                #EXT-X-STREAM-INF:BANDWIDTH=5000000,AUDIO="muxed"
                hi/index.m3u8
                #EXT-X-STREAM-INF:BANDWIDTH=9000000,AUDIO="ghost"
                ghost/index.m3u8
                """.trimIndent(),
            ),
        )
        // No URI on the rendition means the audio is inside the
        // variant; the undeclared group is never saved silently.
        val plans = pickHlsPlansForClip(master)
        assertEquals(1, plans.size)
        assertEquals("hi/index.m3u8", plans[0].variant.uri)
        assertFalse(plans[0].hasSeparateAudio)

        val onlyGhost = assertIs<HlsPlaylist.Master>(
            parseHlsPlaylist(
                """
                #EXTM3U
                #EXT-X-STREAM-INF:BANDWIDTH=9000000,AUDIO="ghost"
                ghost/index.m3u8
                """.trimIndent(),
            ),
        )
        assertTrue(pickHlsPlansForClip(onlyGhost).isEmpty())
        assertTrue(pickHlsPlansForDownload(onlyGhost, preferredHeight = null).isEmpty())
    }

    @Test
    fun codecsThatMp4CannotCopyAreFlaggedBeforeDownloading() {
        assertFalse(hlsCodecsNotCopyableToMp4("avc1.640028,mp4a.40.2"))
        assertFalse(hlsCodecsNotCopyableToMp4("hvc1.2.4.L150,mp4a.40.2"))
        assertFalse(hlsCodecsNotCopyableToMp4(null))
        assertTrue(hlsCodecsNotCopyableToMp4("avc1.640028,ac-3"))
        assertTrue(hlsCodecsNotCopyableToMp4("hvc1.2.4.L150,ec-3"))
        assertTrue(hlsCodecsNotCopyableToMp4("vp09.00.10.08,opus"))
    }

    @Test
    fun muxedSeparateAudioFileNameBecomesMp4() {
        assertEquals("Filme_id1.mp4", hlsMuxedFileName("Filme_id1.ts"))
        assertEquals("Show clip 12-34_13-04_id1.mp4", hlsMuxedFileName("Show clip 12-34_13-04_id1.ts"))
        assertEquals("Filme_id1.mp4", hlsMuxedFileName("Filme_id1.mp4"))
    }

    @Test
    fun mediaPlaylistSegmentsCarryTimingInitAndByteRanges() {
        val playlist = parseHlsPlaylist(
            """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:6.006,
            seg0.m4s
            #EXTINF:6.006,
            seg1.m4s
            #EXT-X-BYTERANGE:1000@2000
            #EXTINF:4.0,
            movie.mp4
            #EXT-X-BYTERANGE:500
            #EXTINF:4.0,
            movie.mp4
            #EXT-X-ENDLIST
            """.trimIndent(),
        )
        val media = assertIs<HlsPlaylist.Media>(playlist)
        assertFalse(media.isLive)
        assertFalse(media.isEncrypted)
        assertEquals(4, media.segments.size)
        assertEquals(0L, media.segments[0].startMs)
        assertEquals(6_006L, media.segments[1].startMs)
        assertEquals("init.mp4", media.segments[0].initUri)
        assertEquals(HlsByteRange(1000L, 2000L), media.segments[2].byteRange)
        // Omitted offset continues after the previous range of the same URI.
        assertEquals(HlsByteRange(500L, 3000L), media.segments[3].byteRange)
    }

    @Test
    fun encryptedAndLivePlaylistsAreFlagged() {
        val encrypted = assertIs<HlsPlaylist.Media>(
            parseHlsPlaylist(
                """
                #EXTM3U
                #EXT-X-KEY:METHOD=AES-128,URI="key.bin"
                #EXTINF:6.0,
                seg0.ts
                #EXT-X-ENDLIST
                """.trimIndent(),
            ),
        )
        assertTrue(encrypted.isEncrypted)

        val live = assertIs<HlsPlaylist.Media>(
            parseHlsPlaylist(
                """
                #EXTM3U
                #EXTINF:6.0,
                seg0.ts
                """.trimIndent(),
            ),
        )
        assertTrue(live.isLive)
        assertNull(parseHlsPlaylist("not a playlist"))
    }

    @Test
    fun segmentSelectionCoversMarkedRangeAndReportsActualEdges() {
        val segments = (0 until 10).map { index ->
            HlsSegment(
                uri = "seg$index.ts",
                startMs = index * 6_000L,
                durationMs = 6_000L,
                initUri = null,
                initByteRange = null,
                byteRange = null,
            )
        }
        val selected = selectHlsSegmentsForClip(segments, startMs = 13_000L, endMs = 31_000L)
        assertEquals(listOf("seg2.ts", "seg3.ts", "seg4.ts", "seg5.ts"), selected.map { it.uri })
        assertEquals(12_000L, selected.first().startMs)
        assertEquals(36_000L, selected.last().endMs)
        assertTrue(selectHlsSegmentsForClip(segments, 90_000L, 95_000L).isEmpty())
    }

    @Test
    fun clipItemNeverCountsAsTheEpisodeDownload() {
        val clip = downloadItem(clipStartMs = 10_000L, clipEndMs = 40_000L)
        val full = downloadItem(clipStartMs = null, clipEndMs = null)
        assertTrue(clip.isClip)
        assertFalse(full.isClip)
        assertTrue(clip.logicalContentKey != full.logicalContentKey)
        assertEquals(
            buildClipLogicalKey("tt1", 1, 2, 10_000L, 40_000L),
            clip.logicalContentKey,
        )
        // Smart Downloads coverage and the episode index ignore the clip.
        assertTrue(coveredEpisodeKeys(listOf(clip), "tt1").isEmpty())
        assertEquals(setOf(1 to 2), coveredEpisodeKeys(listOf(clip, full), "tt1"))
        assertNull(EpisodeDownloadIndex.build(listOf(clip), "tt1").find(1, 2, "tt1:1:2"))
        assertEquals(
            full.id,
            EpisodeDownloadIndex.build(listOf(clip, full), "tt1").find(1, 2, "tt1:1:2")?.id,
        )
    }

    @Test
    fun fullHlsItemCountsAsTheEpisodeDownload() {
        // Unlike a clip, a full HLS download is the episode download:
        // Smart coverage, the episode index and the logical key all
        // treat it as the normal full item, and its probed duration
        // is the player total (the concatenated file declares none).
        val full = downloadItem(clipStartMs = null, clipEndMs = null).copy(
            isHlsDownload = true,
            mediaDurationMs = 2_700_000L,
        )
        assertFalse(full.isClip)
        assertEquals(buildLogicalKey("tt1", 1, 2), full.logicalContentKey)
        assertEquals(setOf(1 to 2), coveredEpisodeKeys(listOf(full), "tt1"))
        assertEquals(
            full.id,
            EpisodeDownloadIndex.build(listOf(full), "tt1").find(1, 2, "tt1:1:2")?.id,
        )
        assertEquals(2_700_000L, full.knownDurationMs)
    }

    @Test
    fun dualAudioChoicePicksChosenRenditionAndDropsMuxedFallback() {
        // Dual audio plus a muxed variant: without a choice the
        // DEFAULT rendition wins with the muxed fallback, as before.
        // Choosing English pins that rendition and drops the fallback,
        // so a codec failure can never silently swap the audio.
        val master = assertIs<HlsPlaylist.Master>(
            parseHlsPlaylist(
                """
                #EXTM3U
                #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Portugues",LANGUAGE="pt",DEFAULT=YES,URI="audio-pt.m3u8"
                #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="English",LANGUAGE="en",URI="audio-en.m3u8"
                #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",NAME="Portugues",LANGUAGE="pt",URI="subs-pt.m3u8"
                #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",NAME="English",LANGUAGE="en",URI="subs-en.m3u8"
                #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720
                mid/index.m3u8
                #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080,AUDIO="aud",SUBTITLES="subs"
                hi/index.m3u8
                """.trimIndent(),
            ),
        )
        assertEquals(2, master.subtitleRenditions.size)
        assertEquals("subs", master.variants[1].subtitlesGroupId)

        val options = hlsDownloadTrackOptions(master)
        assertTrue(options.needsChoice)
        assertEquals(2, options.audioRenditions.size)
        assertEquals(0, options.defaultAudioIndex)
        assertEquals(2, options.subtitleRenditions.size)

        val defaultPlans = pickHlsPlansForDownload(master, preferredHeight = null)
        assertEquals("audio-pt.m3u8", defaultPlans[0].audioRendition?.uri)
        assertEquals(2, defaultPlans.size)
        assertNull(defaultPlans[0].subtitleRendition)

        val chosenPlans = pickHlsPlansForDownload(
            master,
            preferredHeight = null,
            audioSelection = options.audioSelections[1],
            subtitleSelection = options.subtitleSelections[0],
        )
        assertEquals(1, chosenPlans.size)
        assertEquals("hi/index.m3u8", chosenPlans[0].variant.uri)
        assertEquals("audio-en.m3u8", chosenPlans[0].audioRendition?.uri)
        assertEquals("subs-pt.m3u8", chosenPlans[0].subtitleRendition?.uri)
    }

    @Test
    fun chosenTrackGoneFromPlaylistYieldsNoPlan() {
        // The rendition picked before enqueueing disappeared (or the
        // master rotated): no plan at all, so the transfer fails with
        // the chosen-track message instead of substituting another.
        val master = assertIs<HlsPlaylist.Master>(
            parseHlsPlaylist(
                """
                #EXTM3U
                #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Portugues",LANGUAGE="pt",DEFAULT=YES,URI="audio-pt.m3u8"
                #EXT-X-STREAM-INF:BANDWIDTH=5000000,AUDIO="aud"
                hi/index.m3u8
                """.trimIndent(),
            ),
        )
        val goneAudio = HlsTrackSelection(
            groupId = "aud",
            name = "English",
            language = "en",
            indexInGroup = 1,
        )
        assertTrue(
            pickHlsPlansForDownload(master, null, audioSelection = goneAudio)
                .isEmpty(),
        )
        val goneSubtitle = HlsTrackSelection(
            groupId = "subs",
            name = "Portugues",
            language = "pt",
            indexInGroup = 0,
        )
        assertTrue(
            pickHlsPlansForDownload(master, null, subtitleSelection = goneSubtitle)
                .isEmpty(),
        )
        // One audio track and no subtitles: nothing to ask, the old
        // flow downloads directly.
        assertFalse(hlsDownloadTrackOptions(master).needsChoice)
    }

    @Test
    fun subtitleSegmentsMergeIntoOneWebVttSidecar() {
        // Local-clock segments: cues restart near zero each segment
        // and land on the title timeline by segment start. The
        // repeated border cue is deduplicated.
        val merged = mergeHlsSubtitleVtt(
            listOf(
                HlsSubtitleSegmentText(
                    startMs = 0L,
                    durationMs = 6_000L,
                    text = "WEBVTT\n\n00:00:01.000 --> 00:00:03.000\nOla\n",
                ),
                HlsSubtitleSegmentText(
                    startMs = 6_000L,
                    durationMs = 6_000L,
                    text = "WEBVTT\nX-TIMESTAMP-MAP=MPEGTS:540000,LOCAL:00:00:00.000\n\n" +
                        "00:00:00.500 --> 00:00:02.500\nMundo\n",
                ),
            ),
        )
        assertEquals(
            "WEBVTT\n\n" +
                "00:00:01.000 --> 00:00:03.000\nOla\n\n" +
                "00:00:06.500 --> 00:00:08.500\nMundo\n\n",
            merged,
        )
        // No parseable cue anywhere: null, so the chosen subtitle
        // fails clearly instead of saving an empty sidecar.
        assertNull(
            mergeHlsSubtitleVtt(
                listOf(HlsSubtitleSegmentText(0L, 6_000L, "not a subtitle")),
            ),
        )
    }

    @Test
    fun chosenSubtitleSidecarNameFollowsExportName() {
        val item = downloadItem(clipStartMs = null, clipEndMs = null)
        assertEquals(
            "Show S01E02.pt.vtt",
            item.exportSubtitleFileName("pt"),
        )
        assertEquals("Show S01E02.vtt", item.exportSubtitleFileName(null))
    }

    private fun downloadItem(clipStartMs: Long?, clipEndMs: Long?): DownloadItem = DownloadItem(
        id = if (clipStartMs != null) "clip1" else "full1",
        contentType = "series",
        parentMetaId = "tt1",
        parentMetaType = "series",
        videoId = "tt1:1:2",
        title = "Show",
        seasonNumber = 1,
        episodeNumber = 2,
        streamTitle = "1080p",
        providerName = "Addon",
        sourceUrl = "https://cdn.example/ep.m3u8",
        fileName = "Show clip.ts",
        status = DownloadStatus.Completed,
        localFileUri = "file:///downloads/Show clip.ts",
        createdAtEpochMs = 1L,
        updatedAtEpochMs = 1L,
        clipStartMs = clipStartMs,
        clipEndMs = clipEndMs,
    )
}
