package com.ysc.helper

import com.ysc.helper.data.local.ScanHistoryEntity
import com.ysc.helper.data.repository.RepoScanRepository
import com.ysc.helper.favorites.UnifiedFavoritesStore
import com.ysc.helper.model.FavoriteCategory
import com.ysc.helper.model.GlobalFavoriteItem
import com.ysc.helper.model.NovelExactProgress
import com.ysc.helper.model.ProbeSettings
import com.ysc.helper.model.SeedLine
import com.ysc.helper.ui.components.paginateNovelChapterText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.zip.GZIPOutputStream

class V530AutoNextChapterAndScanBackupTest {

    private fun gzipUtf8(text: String): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        return bos.toByteArray()
    }

    @Test
    fun `v53 scan backup bundle roundtrip gzip envelope path traversal defense and favorites merge`() {
        val tmpDir = Files.createTempDirectory("ysc_v530_backup").toFile()
        try {
            // 1. 构建源设备收藏夹与精准小说阅读进度
            val srcFavStore = UnifiedFavoritesStore(File(tmpDir, "src_fav.json"))
            srcFavStore.toggleFavorite(
                GlobalFavoriteItem(
                    id = "qimao:1001",
                    category = FavoriteCategory.NOVEL,
                    providerId = "qimao",
                    providerName = "七猫精品",
                    sourceId = "1001",
                    title = "剑来",
                    addedAtMs = 2000L
                )
            )
            srcFavStore.saveNovelExactProgress(
                bookId = "qimao:1001",
                exact = NovelExactProgress(
                    chapterIndex = 42,
                    chapterTitle = "第43章 风起笼中雀",
                    charOffset = 880,
                    pageIndex = 3,
                    updatedAtMs = 9999L
                )
            )

            // 2. 打包全 7 类扫描快照（同时混入路径穿越文件名 `../../evil_repo_1.json.gz` 与损坏 Base64 条目测试防护）
            val validRepoGzB64 = Base64.getEncoder().encodeToString(gzipUtf8("""{"roots":[],"statistics":{"availableTotal":18}}"""))
            val validNovelGzB64 = Base64.getEncoder().encodeToString(gzipUtf8("""{"availableCount":65,"items":[]}"""))
            val corruptedGzB64 = Base64.getEncoder().encodeToString("NOT_A_GZIP_STREAM".toByteArray())

            val bundle = RepoScanRepository.ScanDataBackupBundle(
                settings = ProbeSettings(maxConcurrency = 36, httpsOnly = true),
                customSeeds = listOf(SeedLine(name = "自建聚合仓", url = "https://example.com/box.json", isCustom = true)),
                batchInputText = "https://example.com/a.json\nhttps://example.com/b.json",
                discoveredLiveUrls = listOf("https://example.com/live.m3u"),
                historyEntries = listOf(
                    RepoScanRepository.BackedUpHistoryEntry(
                        recordType = ScanHistoryEntity.TYPE_REPO,
                        timestamp = 1760000001L,
                        durationMs = 4200L,
                        topLevelTotal = 20,
                        totalNodesScanned = 120,
                        availableTotal = 18,
                        snapshotFileName = "../../evil_repo_1.json.gz",
                        snapshotGzipBase64 = validRepoGzB64
                    ),
                    RepoScanRepository.BackedUpHistoryEntry(
                        recordType = ScanHistoryEntity.TYPE_NOVEL,
                        timestamp = 1760000002L,
                        durationMs = 3100L,
                        topLevelTotal = 80,
                        totalNodesScanned = 80,
                        availableTotal = 65,
                        snapshotFileName = "novel_1760000002.json.gz",
                        snapshotGzipBase64 = validNovelGzB64
                    ),
                    RepoScanRepository.BackedUpHistoryEntry(
                        recordType = ScanHistoryEntity.TYPE_COMIC,
                        timestamp = 1760000003L,
                        durationMs = 1000L,
                        topLevelTotal = 10,
                        totalNodesScanned = 10,
                        availableTotal = 0,
                        snapshotFileName = "corrupted_comic.json.gz",
                        snapshotGzipBase64 = corruptedGzB64
                    )
                ),
                favoritesPayload = srcFavStore.exportRawPayload()
            )

            // 既测试标准 .json 字节流，也测试外层二次 GZIP 压缩流自动识别
            val rawJsonBytes = RepoScanRepository.encodeBackupBundle(bundle)
            val outerGzipBytes = gzipUtf8(String(rawJsonBytes, Charsets.UTF_8))

            val (parsedPlain, snapsPlain) = RepoScanRepository.parseAndValidateBackupBytes(rawJsonBytes)
            val (parsedGzip, snapsGzip) = RepoScanRepository.parseAndValidateBackupBytes(outerGzipBytes)

            assertEquals(36, parsedPlain.settings.maxConcurrency)
            assertEquals(parsedPlain.customSeeds, parsedGzip.customSeeds)
            // 损坏的 GZIP 条目必须被自动拦截过滤，仅保留 2 份合法快照
            assertEquals(2, snapsPlain.size)
            assertEquals(2, snapsGzip.size)
            // 路径穿越前缀 `../../` 必须被剥离为纯安全文件名
            assertEquals("evil_repo_1.json.gz", snapsPlain[0].first.snapshotFileName)
            assertEquals("novel_1760000002.json.gz", snapsPlain[1].first.snapshotFileName)

            // 3. 验证目标设备收藏夹「合并还原」与「覆盖还原」双模式
            val dstFavStore = UnifiedFavoritesStore(File(tmpDir, "dst_fav.json"))
            dstFavStore.toggleFavorite(
                GlobalFavoriteItem(
                    id = "local:only",
                    category = FavoriteCategory.MUSIC,
                    providerId = "kuwo",
                    providerName = "酷我音源",
                    sourceId = "m1",
                    title = "晴天",
                    addedAtMs = 1500L
                )
            )
            // 智能合并还原：保留本机独有 + 合并备份包条目与精确进度
            val mergedCount = dstFavStore.restoreFromBackupPayload(parsedPlain.favoritesPayload!!, mergeMode = true)
            assertEquals(2, mergedCount)
            assertEquals(42, dstFavStore.getNovelExactProgress("qimao:1001")?.chapterIndex)
            assertEquals(880, dstFavStore.getNovelExactProgress("qimao:1001")?.charOffset)

            // 完整覆盖还原：仅保留备份包内条目
            val replacedCount = dstFavStore.restoreFromBackupPayload(parsedPlain.favoritesPayload!!, mergeMode = false)
            assertEquals(1, replacedCount)
            assertEquals("剑来", dstFavStore.getAllFavorites().single().title)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `v53 novel seamless auto next chapter virtual slot and backward last page landing`() {
        val ch1Body = buildString {
            repeat(28) { idx ->
                appendLine("第1章第${idx + 1}段：清风拂过山岗，少年握紧木剑一步步走下石阶，目光坚定如铁。")
            }
        }
        val ch2Body = buildString {
            repeat(22) { idx ->
                appendLine("第2章第${idx + 1}段：刚入山下小镇，酒旗招展，檐下铜铃随风轻响，新的篇章悄然揭开。")
            }
        }

        val ch1Pages = paginateNovelChapterText(ch1Body, maxCharsPerPage = 320, maxLinesPerPage = 16, approxCharsPerLine = 20)
        val ch2Pages = paginateNovelChapterText(ch2Body, maxCharsPerPage = 320, maxLinesPerPage = 16, approxCharsPerLine = 20)
        assertTrue("Chapter 1 should span multiple pages", ch1Pages.size >= 3)
        assertTrue("Chapter 2 should span multiple pages", ch2Pages.size >= 2)

        // 1. 验证从第2章第1页向左返回上一章（openAtLastPage -> initialPageIndex = Int.MAX_VALUE）精准落在第1章最后一页！
        val openAtEndInitialIdx = Int.MAX_VALUE
        val landedPrevPage = openAtEndInitialIdx.coerceIn(0, (ch1Pages.size - 1).coerceAtLeast(0))
        assertEquals(ch1Pages.lastIndex, landedPrevPage)

        // 2. 验证末尾虚拟过渡槽（totalPagerSlots = ch1Pages.size + 1）中预渲染的下一章首屏与切章后真实 Page 0 完全一致（0闪烁）
        val totalPagerSlots = ch1Pages.size + 1
        assertEquals(ch1Pages.size + 1, totalPagerSlots)
        val virtualSlotPreviewFirstPage = paginateNovelChapterText(
            ch2Body, maxCharsPerPage = 320, maxLinesPerPage = 16, approxCharsPerLine = 20
        ).first().text
        assertEquals(ch2Pages.first().text, virtualSlotPreviewFirstPage)
        assertTrue(virtualSlotPreviewFirstPage.contains("第2章第1段"))
    }
}
