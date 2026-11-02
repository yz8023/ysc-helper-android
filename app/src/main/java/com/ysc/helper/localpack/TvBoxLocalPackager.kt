package com.ysc.helper.localpack

import com.ysc.helper.engine.ThreadPoolManager
import com.ysc.helper.live.LivePlaylistParser
import com.ysc.helper.live.LiveSeedProvider
import com.ysc.helper.model.BiecuileExporter
import com.ysc.helper.model.ExportedUrlsConfig
import com.ysc.helper.model.LiveChannelGroup
import com.ysc.helper.model.RepoKind
import com.ysc.helper.model.RepoNode
import com.ysc.helper.network.ProbeHttpClient
import com.ysc.helper.parser.TvBoxPayloadParser
import com.ysc.helper.security.UrlSecurityValidator
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * V4.0 完整版 TVBox / 影视仓离线本地包构建引擎（.zip）：
 *
 * 1. 自动并发拉取已选可用单仓配置，解包图片隐写(**)、CatVod AES-128-CBC(2423)、Base64 为纯净 UTF-8 明文 JSON；
 * 2. 自动解析并并发下载核心 spider (.jar) 插件与相对路径扩展规则 (./ext)，重写为 clan://localhost/TVBox/... 本地协议并重算真实 MD5；
 * 3. 自动打包已测速优选的直播源列表（TVBox/lives/live.txt & live.m3u）并注入本地配置；
 * 4. 同时产出 TVBox/duo.json（本地多仓入口）、TVBox/api.json（最快单仓直连入口）与 TVBox/ysc_biecuile.bcl。
 */
class TvBoxLocalPackager(
    private val threadPoolManager: ThreadPoolManager,
    private val httpClient: ProbeHttpClient
) {
    companion object {
        private const val MAX_PACK_REPOS = 18
        private const val MAX_JAR_DOWNLOADS = 20
        private const val MAX_EXT_DOWNLOADS = 36
        private const val JAR_MAX_BYTES = 16 * 1024 * 1024
        private const val EXT_MAX_BYTES = 1536 * 1024
    }

    data class PackBuildReport(
        val zipBytes: ByteArray,
        val repoCount: Int,
        val jarCount: Int,
        val extCount: Int,
        val liveChannelCount: Int
    )

    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    private data class DownloadedAsset(
        val zipPath: String,
        val clanUri: String,
        val bytes: ByteArray,
        val md5Hex: String
    )

    private data class PackagedRepoEntry(
        val name: String,
        val originalUrl: String,
        val zipPath: String,
        val clanUri: String,
        val jsonBytes: ByteArray,
        val latencyMs: Long
    )

    private data class CandidateSingleRepo(
        val name: String,
        val url: String,
        val latencyMs: Long
    )

    private fun extractUniqueAvailableSingles(
        roots: List<RepoNode>,
        fallbackExported: ExportedUrlsConfig?
    ): List<CandidateSingleRepo> {
        val seen = HashSet<String>()
        val list = ArrayList<CandidateSingleRepo>()
        fun walk(node: RepoNode) {
            if (node.kind.isMulti) {
                node.children.forEach(::walk)
            } else if (node.available && node.kind == RepoKind.SINGLE) {
                val cleaned = UrlSecurityValidator.cleanSourceUrl(node.url)
                val norm = UrlSecurityValidator.normalizeUrl(cleaned)
                if (norm.isNotBlank() && seen.add(norm)) {
                    list.add(
                        CandidateSingleRepo(
                            name = BiecuileExporter.resolveDisplayName(node.name, cleaned),
                            url = cleaned,
                            latencyMs = node.totalMs ?: Long.MAX_VALUE
                        )
                    )
                }
            }
        }
        roots.forEach(::walk)
        if (list.isEmpty() && fallbackExported != null) {
            fallbackExported.urls.forEachIndexed { idx, entry ->
                val cleaned = UrlSecurityValidator.cleanSourceUrl(entry.url)
                val norm = UrlSecurityValidator.normalizeUrl(cleaned)
                if (norm.isNotBlank() && seen.add(norm)) {
                    list.add(
                        CandidateSingleRepo(
                            name = BiecuileExporter.resolveDisplayName(entry.name, cleaned),
                            url = cleaned,
                            latencyMs = (idx + 1).toLong()
                        )
                    )
                }
            }
        }
        return list.sortedBy { it.latencyMs }
    }

    suspend fun buildFullLocalPackToBytes(
        roots: List<RepoNode>,
        fallbackExported: ExportedUrlsConfig? = null,
        liveGroups: List<LiveChannelGroup>,
        selectedLiveUrls: Set<String>,
        httpsOnly: Boolean = false,
        onProgress: (stageText: String, completed: Int, total: Int) -> Unit = { _, _, _ -> }
    ): PackBuildReport = withContext(threadPoolManager.cpuParseDispatcher) {
        val out = ByteArrayOutputStream(512 * 1024)
        val report = buildFullLocalPackToStream(
            outputStream = out,
            roots = roots,
            fallbackExported = fallbackExported,
            liveGroups = liveGroups,
            selectedLiveUrls = selectedLiveUrls,
            httpsOnly = httpsOnly,
            onProgress = onProgress
        )
        report.copy(zipBytes = out.toByteArray())
    }

    suspend fun buildFullLocalPackToStream(
        outputStream: OutputStream,
        roots: List<RepoNode>,
        fallbackExported: ExportedUrlsConfig? = null,
        liveGroups: List<LiveChannelGroup>,
        selectedLiveUrls: Set<String>,
        httpsOnly: Boolean = false,
        onProgress: (stageText: String, completed: Int, total: Int) -> Unit = { _, _, _ -> }
    ): PackBuildReport = withContext(threadPoolManager.cpuParseDispatcher) {
        val allAvailableSingles = extractUniqueAvailableSingles(roots, fallbackExported)
        val usableSingles = allAvailableSingles.take(MAX_PACK_REPOS)
        val fallbackOnlineItems = allAvailableSingles.drop(MAX_PACK_REPOS)

        val totalSteps = (usableSingles.size * 2 + 2).coerceAtLeast(3)
        val stepCounter = AtomicInteger(0)
        onProgress("正在并发拉取并解密单仓 JSON 配置...", 0, totalSteps)

        val jarCache = ConcurrentHashMap<String, DownloadedAsset>()
        val extCache = ConcurrentHashMap<String, DownloadedAsset>()
        val jarCounter = AtomicInteger(0)
        val extCounter = AtomicInteger(0)

        val liveTxtContent = if (selectedLiveUrls.isNotEmpty() && liveGroups.isNotEmpty()) {
            LivePlaylistParser.buildTvBoxTxtPlaylist(liveGroups, selectedLiveUrls)
        } else {
            ""
        }
        val liveM3uContent = if (selectedLiveUrls.isNotEmpty() && liveGroups.isNotEmpty()) {
            LivePlaylistParser.buildM3uPlaylist(liveGroups, selectedLiveUrls)
        } else {
            ""
        }
        val hasLocalLive = liveTxtContent.isNotBlank()

        val packagedRepos = coroutineScope {
            val sem = Semaphore(8)
            usableSingles.mapIndexed { idx, repo ->
                async(threadPoolManager.probeIoDispatcher) {
                    sem.withPermit {
                        val resp = httpClient.fetch(
                            rawUrl = repo.url,
                            connectTimeoutMs = 4500L,
                            readTimeoutMs = 6500L,
                            httpsOnly = httpsOnly
                        )
                        val done1 = stepCounter.incrementAndGet()
                        onProgress("解密配置: ${repo.name}", done1, totalSteps)

                        if (!resp.ok || resp.bodyBytes.isEmpty()) return@withPermit null
                        val decodedObj = TvBoxPayloadParser.decodeToJsonObject(resp.bodyBytes)
                            ?: return@withPermit null

                        val rewrittenObj = rewriteSingleRepoJson(
                            root = decodedObj,
                            baseRepoUrl = resp.finalUrl.ifBlank { repo.url },
                            hasLocalLive = hasLocalLive,
                            httpsOnly = httpsOnly,
                            jarCache = jarCache,
                            extCache = extCache,
                            jarCounter = jarCounter,
                            extCounter = extCounter
                        )

                        val safeSlug = sanitizeFileName(repo.name).ifBlank { "line_${idx + 1}" }
                        val fileName = String.format(Locale.US, "repo_%02d_%s.json", idx + 1, safeSlug)
                        val zipPath = "TVBox/repos/$fileName"
                        val clanUri = "clan://localhost/$zipPath"
                        val serialized = prettyJson.encodeToString(JsonObject.serializer(), rewrittenObj)
                            .toByteArray(StandardCharsets.UTF_8)

                        val done2 = stepCounter.incrementAndGet()
                        onProgress("打包插件与依赖: ${repo.name}", done2, totalSteps)

                        PackagedRepoEntry(
                            name = repo.name,
                            originalUrl = repo.url,
                            zipPath = zipPath,
                            clanUri = clanUri,
                            jsonBytes = serialized,
                            latencyMs = repo.latencyMs
                        )
                    }
                }
            }.awaitAll().filterNotNull()
        }

        onProgress("正在封装 TVBox 离线 ZIP 压缩包...", totalSteps - 1, totalSteps)

        val writtenPaths = HashSet<String>()
        ZipOutputStream(outputStream.buffered()).use { zos ->
            fun putEntryBytes(path: String, data: ByteArray) {
                if (!writtenPaths.add(path)) return
                val entry = ZipEntry(path)
                zos.putNextEntry(entry)
                zos.write(data)
                zos.closeEntry()
            }

            // 1. 写入所有解密后的单仓 JSON
            for (pkg in packagedRepos) {
                putEntryBytes(pkg.zipPath, pkg.jsonBytes)
            }

            // 2. 写入所有下载成功的 Spider JAR 插件
            for (jar in jarCache.values.sortedBy { it.zipPath }) {
                putEntryBytes(jar.zipPath, jar.bytes)
            }

            // 3. 写入所有本地化的相对路径扩展文件
            for (ext in extCache.values.sortedBy { it.zipPath }) {
                putEntryBytes(ext.zipPath, ext.bytes)
            }

            // 4. 写入本地直播列表
            var exportedLiveCount = 0
            if (hasLocalLive) {
                putEntryBytes("TVBox/lives/live.txt", liveTxtContent.toByteArray(StandardCharsets.UTF_8))
                putEntryBytes("TVBox/lives/live.m3u", liveM3uContent.toByteArray(StandardCharsets.UTF_8))
                exportedLiveCount = selectedLiveUrls.size
            }

            // 5. 生成主单仓入口 TVBox/api.json（取延迟最低的已打包单仓）
            val primaryRepo = packagedRepos.minByOrNull { if (it.latencyMs > 0) it.latencyMs else Long.MAX_VALUE }
            if (primaryRepo != null) {
                putEntryBytes("TVBox/api.json", primaryRepo.jsonBytes)
            }

            // 6. 生成本地多仓总入口 TVBox/duo.json
            val duoJsonObj = buildJsonObject {
                put(
                    "urls",
                    buildJsonArray {
                        for (pkg in packagedRepos) {
                            add(
                                buildJsonObject {
                                    put("url", pkg.clanUri)
                                    put("name", "📦[本地] ${pkg.name}")
                                }
                            )
                        }
                        for (online in fallbackOnlineItems) {
                            add(
                                buildJsonObject {
                                    put("url", online.url)
                                    put("name", "🌐[在线] ${online.name}")
                                }
                            )
                        }
                    }
                )
            }
            putEntryBytes(
                "TVBox/duo.json",
                prettyJson.encodeToString(JsonObject.serializer(), duoJsonObj).toByteArray(StandardCharsets.UTF_8)
            )

            // 7. 同步附赠别催了 (biecuile) .bcl 专属配置
            val bclText = BiecuileExporter.formatBclJson(
                roots = roots,
                fallbackExported = fallbackExported
            )
            if (!bclText.isNullOrBlank()) {
                putEntryBytes(
                    "TVBox/ysc_biecuile.bcl",
                    bclText.toByteArray(StandardCharsets.UTF_8)
                )
            }

            // 8. 写入清晰中文使用说明
            val readmeText = buildReadmeText(
                repoCount = packagedRepos.size,
                jarCount = jarCache.size,
                extCount = extCache.size,
                liveCount = exportedLiveCount
            )
            putEntryBytes("TVBox/README_使用说明.txt", readmeText.toByteArray(StandardCharsets.UTF_8))
        }

        onProgress("离线本地包构建完成", totalSteps, totalSteps)

        PackBuildReport(
            zipBytes = ByteArray(0),
            repoCount = packagedRepos.size,
            jarCount = jarCache.size,
            extCount = extCache.size,
            liveChannelCount = if (hasLocalLive) selectedLiveUrls.size else 0
        )
    }

    private suspend fun rewriteSingleRepoJson(
        root: JsonObject,
        baseRepoUrl: String,
        hasLocalLive: Boolean,
        httpsOnly: Boolean,
        jarCache: ConcurrentHashMap<String, DownloadedAsset>,
        extCache: ConcurrentHashMap<String, DownloadedAsset>,
        jarCounter: AtomicInteger,
        extCounter: AtomicInteger
    ): JsonObject {
        val baseHttpUrl = baseRepoUrl.toHttpUrlOrNull()
        val mutable = LinkedHashMap<String, JsonElement>(root)

        // 1. 处理顶层 spider 插件包
        val spiderRaw = (root["spider"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
        if (spiderRaw.isNotEmpty()) {
            val rewrittenSpider = localizeSpiderField(
                rawSpider = spiderRaw,
                baseHttpUrl = baseHttpUrl,
                httpsOnly = httpsOnly,
                jarCache = jarCache,
                jarCounter = jarCounter
            )
            mutable["spider"] = JsonPrimitive(rewrittenSpider)
        }

        // 2. 处理 sites 数组中的相对路径 jar 与 ext
        val sitesArr = root["sites"] as? JsonArray
        if (sitesArr != null) {
            val newSites = ArrayList<JsonElement>(sitesArr.size)
            for (siteEl in sitesArr) {
                val siteObj = siteEl as? JsonObject
                if (siteObj == null) {
                    newSites.add(siteEl)
                    continue
                }
                val siteMap = LinkedHashMap<String, JsonElement>(siteObj)

                val siteJar = (siteObj["jar"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
                if (siteJar.isNotEmpty()) {
                    siteMap["jar"] = JsonPrimitive(
                        localizeSpiderField(
                            rawSpider = siteJar,
                            baseHttpUrl = baseHttpUrl,
                            httpsOnly = httpsOnly,
                            jarCache = jarCache,
                            jarCounter = jarCounter
                        )
                    )
                }

                val siteApi = (siteObj["api"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
                if (siteApi.startsWith("./") || siteApi.startsWith("../")) {
                    val resolvedApi = baseHttpUrl?.resolve(siteApi)?.toString()
                    if (resolvedApi != null) {
                        val localizedApi = maybeLocalizeExtResource(
                            resolvedUrl = resolvedApi,
                            httpsOnly = httpsOnly,
                            extCache = extCache,
                            extCounter = extCounter
                        )
                        siteMap["api"] = JsonPrimitive(localizedApi)
                    }
                }

                val siteExt = siteObj["ext"]
                if (siteExt is JsonPrimitive && siteExt.isString) {
                    val extStr = siteExt.content.trim()
                    if (extStr.startsWith("./") || extStr.startsWith("../")) {
                        val resolvedExt = baseHttpUrl?.resolve(extStr)?.toString()
                        if (resolvedExt != null) {
                            val localizedExt = maybeLocalizeExtResource(
                                resolvedUrl = resolvedExt,
                                httpsOnly = httpsOnly,
                                extCache = extCache,
                                extCounter = extCounter
                            )
                            siteMap["ext"] = JsonPrimitive(localizedExt)
                        }
                    }
                }

                newSites.add(JsonObject(siteMap))
            }
            mutable["sites"] = JsonArray(newSites)
        }

        // 3. 若已勾选可用直播源，将本地直播列表挂载到首项，实现离线秒开电视直播
        if (hasLocalLive) {
            val localLiveEntry = buildJsonObject {
                put("name", "📺 本地优选直播")
                put("type", 0)
                put("url", "clan://localhost/TVBox/lives/live.txt")
                put("epg", "${LiveSeedProvider.DEFAULT_EPG_XML_URL}?ch={name}&date={date}")
            }
            val existingLives = (root["lives"] as? JsonArray)?.toList().orEmpty()
            mutable["lives"] = buildJsonArray {
                add(localLiveEntry)
                existingLives.forEach { add(it) }
            }
        }

        return JsonObject(mutable)
    }

    private suspend fun localizeSpiderField(
        rawSpider: String,
        baseHttpUrl: okhttp3.HttpUrl?,
        httpsOnly: Boolean,
        jarCache: ConcurrentHashMap<String, DownloadedAsset>,
        jarCounter: AtomicInteger
    ): String {
        if (rawSpider.startsWith("clan://", ignoreCase = true)) return rawSpider

        val parts = rawSpider.split(';')
        val rawUrlPart = parts.firstOrNull()?.trim().orEmpty()
        if (rawUrlPart.isEmpty()) return rawSpider

        val resolvedUrl = when {
            rawUrlPart.startsWith("http://", ignoreCase = true) ||
                rawUrlPart.startsWith("https://", ignoreCase = true) -> rawUrlPart
            baseHttpUrl != null -> baseHttpUrl.resolve(rawUrlPart)?.toString() ?: return rawSpider
            else -> return rawSpider
        }

        val cached = jarCache[resolvedUrl]
        if (cached != null) {
            return formatSpiderWithMd5IfNeeded(cached, parts)
        }

        if (jarCounter.get() < MAX_JAR_DOWNLOADS) {
            val resp = httpClient.fetch(
                rawUrl = resolvedUrl,
                connectTimeoutMs = 4500L,
                readTimeoutMs = 8000L,
                httpsOnly = httpsOnly,
                maxResponseBytes = JAR_MAX_BYTES
            )
            if (resp.ok && resp.bodyBytes.size >= 512 && !looksLikeHtmlError(resp.bodyBytes)) {
                val idx = jarCounter.incrementAndGet()
                val zipPath = String.format(Locale.US, "TVBox/jars/spider_%02d.jar", idx)
                val clanUri = "clan://localhost/$zipPath"
                val md5 = md5Hex(resp.bodyBytes)
                val asset = DownloadedAsset(zipPath, clanUri, resp.bodyBytes, md5)
                jarCache[resolvedUrl] = asset
                return formatSpiderWithMd5IfNeeded(asset, parts)
            }
        }

        // 若下载超时或超出配额，至少将相对路径重写为完整绝对在线 URL，避免 clan:// 下相对路径失效
        val tail = parts.drop(1).joinToString(";")
        return if (tail.isNotEmpty()) "$resolvedUrl;$tail" else resolvedUrl
    }

    private fun formatSpiderWithMd5IfNeeded(asset: DownloadedAsset, originalParts: List<String>): String {
        val hasMd5Tag = originalParts.any { it.equals("md5", ignoreCase = true) }
        return if (hasMd5Tag) {
            "${asset.clanUri};md5;${asset.md5Hex}"
        } else {
            asset.clanUri
        }
    }

    private suspend fun maybeLocalizeExtResource(
        resolvedUrl: String,
        httpsOnly: Boolean,
        extCache: ConcurrentHashMap<String, DownloadedAsset>,
        extCounter: AtomicInteger
    ): String {
        extCache[resolvedUrl]?.let { return it.clanUri }

        val cleanPath = resolvedUrl.substringBefore('?').lowercase(Locale.ROOT)
        val extSuffix = when {
            cleanPath.endsWith(".json") -> ".json"
            cleanPath.endsWith(".js") -> ".js"
            cleanPath.endsWith(".txt") -> ".txt"
            cleanPath.endsWith(".py") -> ".py"
            else -> return resolvedUrl
        }

        if (extCounter.get() >= MAX_EXT_DOWNLOADS) return resolvedUrl

        val resp = httpClient.fetch(
            rawUrl = resolvedUrl,
            connectTimeoutMs = 3500L,
            readTimeoutMs = 4500L,
            httpsOnly = httpsOnly,
            maxResponseBytes = EXT_MAX_BYTES
        )
        if (resp.ok && resp.bodyBytes.isNotEmpty() && !looksLikeHtmlError(resp.bodyBytes)) {
            val idx = extCounter.incrementAndGet()
            val zipPath = String.format(Locale.US, "TVBox/ext/ext_%02d%s", idx, extSuffix)
            val clanUri = "clan://localhost/$zipPath"
            val asset = DownloadedAsset(zipPath, clanUri, resp.bodyBytes, md5Hex(resp.bodyBytes))
            extCache[resolvedUrl] = asset
            return clanUri
        }

        return resolvedUrl
    }

    private fun looksLikeHtmlError(bytes: ByteArray): Boolean {
        val head = String(bytes, 0, minOf(bytes.size, 256), StandardCharsets.UTF_8).trimStart()
        return head.startsWith("<!DOCTYPE html", ignoreCase = true) ||
            head.startsWith("<html", ignoreCase = true)
    }

    private fun sanitizeFileName(raw: String): String {
        return raw.replace(Regex("""[^\w\u4e00-\u9fa5\-]+"""), "_")
            .trim('_')
            .take(24)
    }

    private fun md5Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("MD5").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    private fun buildReadmeText(
        repoCount: Int,
        jarCount: Int,
        extCount: Int,
        liveCount: Int
    ): String {
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date())
        return buildString {
            appendLine("==========================================================")
            appendLine("  影视仓接口助手 V4.0 — 全量离线本地包 (TVBox / 影视仓通用)")
            appendLine("==========================================================")
            appendLine("打包时间: $now")
            appendLine("内置已解密单仓: $repoCount 个")
            appendLine("内置离线 JAR 爬虫包: $jarCount 个")
            appendLine("内置本地化扩展规则: $extCount 个")
            appendLine("内置实测直播频道: $liveCount 条")
            appendLine()
            appendLine("【使用方法（电视 / 盒子 / 手机通用）】")
            appendLine("1. 将本压缩包解压，确保生成在内置存储根目录：/sdcard/TVBox/")
            appendLine("   （即文件完整路径为 /sdcard/TVBox/duo.json 和 /sdcard/TVBox/api.json）")
            appendLine("2. 在影视仓 / TVBox / FongMi 授予「所有文件访问权限 / 存储权限」。")
            appendLine("3. 打开配置地址输入框，填入以下本地协议地址即可离线秒开：")
            appendLine()
            appendLine("   ▶ 多仓总入口（强烈推荐）：")
            appendLine("     clan://localhost/TVBox/duo.json")
            appendLine()
            appendLine("   ▶ 最快单仓直连入口：")
            appendLine("     clan://localhost/TVBox/api.json")
            appendLine()
            appendLine("   ▶ 本地直播源独立入口：")
            appendLine("     clan://localhost/TVBox/lives/live.txt")
            appendLine()
            appendLine("   ▶ 别催了 (biecuile) 用户：")
            appendLine("     直接导入包内的 TVBox/ysc_biecuile.bcl 文件即可。")
            appendLine("==========================================================")
        }
    }
}
