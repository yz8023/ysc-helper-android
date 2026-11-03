package com.ysc.helper

import com.ysc.helper.audio.AudioMediaEngine
import com.ysc.helper.comic.ComicReaderEngine
import com.ysc.helper.duanju.ShortDramaEngine
import com.ysc.helper.engine.ThreadPoolManager
import com.ysc.helper.favorites.UnifiedFavoritesStore
import com.ysc.helper.model.DramaItem
import com.ysc.helper.model.FavoriteCategory
import com.ysc.helper.model.GlobalFavoriteItem
import com.ysc.helper.network.LocalLanShareServer
import com.ysc.helper.network.ProbeHttpClient
import com.ysc.helper.novel.NovelEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class V50AllInOneFeaturesTest {

    @Test
    fun `test reverse engineered ikanbotToken dynamic offset signature`() {
        // 构造长度充足的 e_token 种子，验证真果鉴 0.2.171 provider_ikanbot.go 同构偏移切片算法
        val seed = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        // videoId = "851243" -> 末尾4位 '1','2','4','3':
        // '1' (1%3+1=2) -> offset=2 -> seed[2..10) = "23456789", offset=10
        // '2' (2%3+1=3) -> offset=13 -> seed[13..21) = "defghijk", offset=21
        // '4' (4%3+1=2) -> offset=23 -> seed[23..31) = "nopqrstu", offset=31
        // '3' (3%3+1=1) -> offset=32 -> seed[32..40) = "wxyzABCD", offset=40
        val token = ShortDramaEngine.computeIkanbotToken("851243", seed)
        assertEquals("23456789defghijknopqrstuwxyzABCD", token)
        assertNull(ShortDramaEngine.computeIkanbotToken("abc", seed))
        assertNull(ShortDramaEngine.computeIkanbotToken("851243", "too_short"))
    }

    @Test
    fun `test baozi comic dead cdn rewrite to s2 baozimh`() {
        val rawDead = "https://s1.bzcdn.net/scomic/dafengdagengren/0/0-3f8a.jpg"
        val rewritten = ComicReaderEngine.rewriteBaoziImageCdn(rawDead)
        assertEquals("https://s2.baozimh.com/scomic/dafengdagengren/0/0-3f8a.jpg", rewritten)

        val mkzImage = "https://img.mkzcdn.com/comic/page/001.jpg!page-1200-x"
        assertEquals(mkzImage, ComicReaderEngine.rewriteBaoziImageCdn(mkzImage))
    }

    @Test
    fun `test qimao novel md5 sign and aes cbc decryption`() {
        val sign = NovelEngine.signQimaoMap(mapOf("id" to "1996719", "chapterId" to "17466936710001"))
        assertEquals(32, sign.length)

        // 构造 AES-128-CBC 加密正文（前16字节 IV + 密文）验证解密与纯净分段排版
        val ivBytes = "1234567890abcdef".toByteArray(StandardCharsets.UTF_8)
        val keyBytes = "242ccb8230d709e1".toByteArray(StandardCharsets.UTF_8)
        val plain = "<p>第一段仙路漫漫。</p><br/>第二段破空而行！"
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(ivBytes))
        val encBytes = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
        val combinedB64 = Base64.getEncoder().encodeToString(ivBytes + encBytes)

        val decrypted = NovelEngine.decryptQimaoContent(combinedB64)
        assertTrue(decrypted.contains("　　第一段仙路漫漫。"))
        assertTrue(decrypted.contains("　　第二段破空而行！"))
        assertFalse(decrypted.contains("<p>"))
    }

    @Test
    fun `test unified global favorites store statistics and legacy migration`() {
        val tmpDir = Files.createTempDirectory("ysc_v50_fav_test").toFile()
        try {
            val storeFile = File(tmpDir, "global_favorites_v50.json")
            val store = UnifiedFavoritesStore(storeFile)

            // 1. 迁移 V4.1 旧版短剧收藏
            store.migrateLegacyDramas(
                listOf(
                    DramaItem(
                        id = "yaguo:101",
                        providerId = "yaguo",
                        providerName = "芽果短剧",
                        sourceId = "101",
                        title = "测试短剧"
                    )
                )
            )
            // 2. 新增其余 4 大品类收藏（漫画 / 小说 / 听书 / 音乐）
            store.toggleFavorite(
                GlobalFavoriteItem("mkzhan:202", FavoriteCategory.COMIC, "mkzhan", "漫客栈", "202", "测试漫画")
            )
            store.toggleFavorite(
                GlobalFavoriteItem("qimao:303", FavoriteCategory.NOVEL, "qimao", "七猫精品", "303", "测试小说")
            )
            store.toggleFavorite(
                GlobalFavoriteItem("bookan:404", FavoriteCategory.AUDIOBOOK, "bookan", "博看听书", "404", "测试有声书")
            )
            store.toggleFavorite(
                GlobalFavoriteItem("kuwo:505", FavoriteCategory.MUSIC, "kuwo", "酷我音乐", "505", "测试歌曲")
            )
            store.saveProgress("qimao:303", 18, "第19章 凌霄殿")

            val stats = store.computeStatistics()
            assertEquals(5, stats.totalCount)
            assertEquals(1, stats.dramaVodCount)
            assertEquals(1, stats.comicCount)
            assertEquals(1, stats.novelCount)
            assertEquals(1, stats.audiobookCount)
            assertEquals(1, stats.musicCount)

            // 3. 验证持久化重新加载与阅读进度
            val reloaded = UnifiedFavoritesStore(storeFile)
            assertEquals(5, reloaded.computeStatistics().totalCount)
            val novelFav = reloaded.getByCategory(FavoriteCategory.NOVEL).single()
            assertEquals(18, novelFav.lastProgressIndex)
            assertEquals("第19章 凌霄殿", novelFav.lastProgressTitle)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `test loose url encoding for lx music and wudaozhe chinese paths`() {
        val rawLx = "https://tvbox.moliys.icu/yinyuan/FreeListen 1.1.2(原小熊猫).js"
        val encoded = AudioMediaEngine.encodeLooseHttpUrl(rawLx)
        assertFalse(encoded.contains(" "))
        assertTrue(encoded.startsWith("https://tvbox.moliys.icu/yinyuan/FreeListen%201.1.2"))

        val wdzUrl = "https://x.wudaozhe.net/cy/音源.json"
        val encodedWdz = AudioMediaEngine.encodeLooseHttpUrl(wdzUrl)
        assertTrue(encodedWdz.contains("%E9%9F%B3%E6%BA%90.json"))
    }

    @Test
    fun `test v50 lan gateway serves novel music tingshu danmu and ikanbot routes`() {
        val pool = ThreadPoolManager(initialConcurrency = 8)
        val client = ProbeHttpClient(pool) { false }
        val dramaEngine = ShortDramaEngine(pool, client)

        val server = LocalLanShareServer(
            vodJsonProvider = { """{"urls":[]}""" },
            liveM3uProvider = { "#EXTM3U\n" },
            liveTxtProvider = { "" },
            yscDirectSingleProvider = { baseOrigin -> dramaEngine.buildGatewayTvBoxSingleRepoJson(baseOrigin) },
            novelLegadoProvider = { """[{"bookSourceName":"测试书源"}]""" },
            musicLxProvider = { """[{"name":"长青音源"}]""" },
            tingshuProvider = { """[{"bookSourceName":"博看有声"}]""" },
            danmuJsonProvider = { """[{"name":"悟道者ecs弹幕","url":"http://ecs.dysobo.cn:9321/87654321"}]""" },
            onRequestServed = {}
        )
        val port = server.start(preferredPort = 0).getOrThrow()
        try {
            fun getBody(path: String): String {
                val conn = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
                conn.connectTimeout = 3000
                conn.readTimeout = 3000
                assertEquals(200, conn.responseCode)
                return conn.inputStream.bufferedReader(StandardCharsets.UTF_8).readText()
            }

            assertTrue(getBody("/ysc_direct.json").contains("ysc_gw_ikanbot"))
            assertTrue(getBody("/novel_legado.json").contains("测试书源"))
            assertTrue(getBody("/music_lx.json").contains("长青音源"))
            assertTrue(getBody("/tingshu.json").contains("博看有声"))
            assertTrue(getBody("/danmu.json").contains("ecs.dysobo.cn:9321"))
        } finally {
            server.stop()
            pool.close()
        }
    }
}
