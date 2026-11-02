package com.ysc.helper.parser

import com.ysc.helper.model.PayloadFormat
import com.ysc.helper.model.RepoKind
import com.ysc.helper.model.SeedLine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.charset.StandardCharsets
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

object TvBoxPayloadParser {

    private val SINGLE_KEYS = listOf("spider", "sites", "lives", "parses")

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
        allowTrailingComma = true
    }

    data class ParsedRepoPayload(
        val kind: RepoKind,
        val format: PayloadFormat,
        val name: String,
        val siteCount: Int,
        val hasCleartextSpiderJar: Boolean,
        val subEntries: List<SeedLine>,
        val liveUrls: List<String> = emptyList()
    )

    /**
     * 全生态影视仓/TVBox 配置解码与分类器：
     * 支持：标准 JSON、带注释/尾逗号 JSON、图片隐写(** + Base64)、纯 Base64、CatVod 2423($#...#$) AES-128-CBC 加密格式。
     */
    fun parsePayload(rawBytes: ByteArray): ParsedRepoPayload? {
        if (rawBytes.isEmpty()) return null

        // 1. 尝试 UTF-8 文本解码直接解析（明文 JSON / 带注释 JSON / AES Hex / 纯 Base64）
        val rawText = String(rawBytes, StandardCharsets.UTF_8)
            .removePrefix("\uFEFF")
            .trim()

        // 1a. 明文标准 JSON 快速通道
        if (rawText.startsWith("{")) {
            tryParseStrictJsonObject(rawText)?.let { obj ->
                return classifyJsonObject(obj, PayloadFormat.PLAIN_JSON)
            }
        }

        // 1b. 状态机剥离注释与尾随逗号（JSON5 / 带注释配置）
        if (rawText.contains('{')) {
            val stripped = stripCommentsAndTrailingCommas(rawText)
            val firstBrace = stripped.indexOf('{')
            if (firstBrace >= 0) {
                val candidate = stripped.substring(firstBrace)
                tryParseStrictJsonObject(candidate)?.let { obj ->
                    val fmt = if (candidate == rawText) PayloadFormat.PLAIN_JSON else PayloadFormat.JSON_RELAXED
                    return classifyJsonObject(obj, fmt)
                }
            }
        }

        // 2. 检测影视仓/CatVod 图片隐写协议：二进制文件末尾拼接 "**" + Base64(JSON)
        decodeStegoAfterDoubleStar(rawBytes)?.let { decoded ->
            parseDecodedJsonText(decoded)?.let { obj ->
                return classifyJsonObject(obj, PayloadFormat.IMAGE_STEGO)
            }
        }

        // 3. 检测 CatVod 2423 ($#key#$cipher+iv) AES-128-CBC Hex 加密配置
        if (rawText.startsWith("2423", ignoreCase = true)) {
            decryptCatVodAesHex(rawText)?.let { decrypted ->
                parseDecodedJsonText(decrypted)?.let { obj ->
                    return classifyJsonObject(obj, PayloadFormat.AES_HEX)
                }
            }
        }

        // 4. 检测纯 Base64 编码的 JSON 配置
        decodePureBase64(rawText)?.let { decoded ->
            parseDecodedJsonText(decoded)?.let { obj ->
                return classifyJsonObject(obj, PayloadFormat.BASE64_JSON)
            }
        }

        return null
    }

    /**
     * V4.0 离线本地包专用：将任意混淆/隐写/加密/带注释的原始响应字节解包为标准可解析 JsonObject
     */
    fun decodeToJsonObject(rawBytes: ByteArray): JsonObject? {
        if (rawBytes.isEmpty()) return null
        val rawText = String(rawBytes, StandardCharsets.UTF_8)
            .removePrefix("\uFEFF")
            .trim()

        if (rawText.startsWith("{")) {
            tryParseStrictJsonObject(rawText)?.let { return it }
        }
        if (rawText.contains('{')) {
            val stripped = stripCommentsAndTrailingCommas(rawText)
            val firstBrace = stripped.indexOf('{')
            if (firstBrace >= 0) {
                tryParseStrictJsonObject(stripped.substring(firstBrace))?.let { return it }
            }
        }
        decodeStegoAfterDoubleStar(rawBytes)?.let { decoded ->
            parseDecodedJsonText(decoded)?.let { return it }
        }
        if (rawText.startsWith("2423", ignoreCase = true)) {
            decryptCatVodAesHex(rawText)?.let { decrypted ->
                parseDecodedJsonText(decrypted)?.let { return it }
            }
        }
        decodePureBase64(rawText)?.let { decoded ->
            parseDecodedJsonText(decoded)?.let { return it }
        }
        return null
    }

    private fun parseDecodedJsonText(text: String): JsonObject? {
        val clean = text.removePrefix("\uFEFF").trim()
        tryParseStrictJsonObject(clean)?.let { return it }
        val stripped = stripCommentsAndTrailingCommas(clean)
        val idx = stripped.indexOf('{')
        if (idx >= 0) {
            return tryParseStrictJsonObject(stripped.substring(idx))
        }
        return null
    }

    private fun tryParseStrictJsonObject(text: String): JsonObject? {
        return try {
            val element: JsonElement = lenientJson.parseToJsonElement(text)
            element as? JsonObject
        } catch (_: Exception) {
            null
        }
    }

    private fun classifyJsonObject(obj: JsonObject, format: PayloadFormat): ParsedRepoPayload {
        val repoName = obj["name"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }.orEmpty()

        val storeHouseArr = obj["storeHouse"] as? JsonArray
        val urlsArr = obj["urls"] as? JsonArray

        val subList = mutableListOf<SeedLine>()
        storeHouseArr?.forEach { item ->
            val map = item as? JsonObject ?: return@forEach
            val sName = map["sourceName"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }.orEmpty()
            val sUrl = map["sourceUrl"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }.orEmpty()
            if (sUrl.isNotBlank()) subList.add(SeedLine(sName, sUrl))
        }
        urlsArr?.forEach { item ->
            val map = item as? JsonObject ?: return@forEach
            val uName = map["name"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }.orEmpty()
            val uUrl = map["url"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }.orEmpty()
            if (uUrl.isNotBlank()) subList.add(SeedLine(uName, uUrl))
        }

        val kind = when {
            storeHouseArr != null && subList.isNotEmpty() && storeHouseArr.any {
                (it as? JsonObject)?.get("sourceUrl") != null
            } -> RepoKind.MULTI_STOREHOUSE

            urlsArr != null && subList.isNotEmpty() && urlsArr.any {
                (it as? JsonObject)?.get("url") != null
            } -> RepoKind.MULTI_URLS

            SINGLE_KEYS.any { key ->
                val v = obj[key]
                v != null && v.toString() != "null" && v.toString() != "\"\"" && v.toString() != "[]"
            } -> RepoKind.SINGLE

            else -> RepoKind.UNKNOWN
        }

        val sitesCount = (obj["sites"] as? JsonArray)?.size ?: 0
        val spiderVal = obj["spider"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }.orEmpty()
        val hasCleartextSpider = spiderVal.trim().startsWith("http://", ignoreCase = true)

        val extractedLives = mutableListOf<String>()
        (obj["lives"] as? JsonArray)?.forEach { liveEl ->
            val liveObj = liveEl as? JsonObject ?: return@forEach
            liveObj["url"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
                ?.takeIf { it.startsWith("http", ignoreCase = true) }
                ?.let(extractedLives::add)
            (liveObj["channels"] as? JsonArray)?.forEach { chEl ->
                val chObj = chEl as? JsonObject ?: return@forEach
                (chObj["urls"] as? JsonArray)?.forEach { uEl ->
                    runCatching { uEl.jsonPrimitive.content }.getOrNull()
                        ?.substringBefore('$')
                        ?.takeIf { it.startsWith("http", ignoreCase = true) }
                        ?.let(extractedLives::add)
                }
            }
        }

        return ParsedRepoPayload(
            kind = kind,
            format = format,
            name = repoName,
            siteCount = sitesCount,
            hasCleartextSpiderJar = hasCleartextSpider,
            subEntries = subList,
            liveUrls = extractedLives.distinct()
        )
    }

    /**
     * V3.0 多行粘贴输入解析（对应 V3.0 readInputLines）：
     * 按行切分，自动忽略空行与 '#' 注释行，同时兼容纯 URL 或「名称,URL」「名称 URL」写法。
     */
    fun parseBatchInputLines(rawText: String): List<SeedLine> {
        if (rawText.isBlank()) return emptyList()
        val out = ArrayList<SeedLine>()
        for (rawLine in rawText.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val httpIdx = trimmed.indexOf("http://", ignoreCase = true)
                .takeIf { it >= 0 } ?: trimmed.indexOf("https://", ignoreCase = true)
            if (httpIdx > 0) {
                val namePart = trimmed.substring(0, httpIdx).trim(' ', ',', '，', '\t', ':', '：', '-')
                val urlPart = trimmed.substring(httpIdx).trim()
                out.add(SeedLine(name = namePart, url = urlPart, isCustom = true))
            } else {
                out.add(SeedLine(name = "", url = trimmed, isCustom = true))
            }
        }
        return out
    }

    /**
     * 词法状态机：安全剥离 JSON 中的 // 单行注释、块注释以及对象/数组末尾多余逗号，
     * 绝不误伤双引号字符串内部的 "http://" 或斜杠星号序列！
     */
    fun stripCommentsAndTrailingCommas(input: String): String {
        val sb = StringBuilder(input.length)
        var i = 0
        val n = input.length
        var inString = false
        var escaped = false

        while (i < n) {
            val c = input[i]
            if (inString) {
                sb.append(c)
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
                i++
                continue
            }

            if (c == '"') {
                inString = true
                sb.append(c)
                i++
                continue
            }

            // 单行注释 //
            if (c == '/' && i + 1 < n && input[i + 1] == '/') {
                i += 2
                while (i < n && input[i] != '\n' && input[i] != '\r') {
                    i++
                }
                continue
            }

            // 块注释 /* ... */
            if (c == '/' && i + 1 < n && input[i + 1] == '*') {
                i += 2
                while (i + 1 < n && !(input[i] == '*' && input[i + 1] == '/')) {
                    i++
                }
                i += 2
                continue
            }

            sb.append(c)
            i++
        }

        // 第二遍：安全消除字符串外的尾随逗号（如 [a, b, ] 或 {"k": 1, }）
        val cleanComments = sb.toString()
        val out = StringBuilder(cleanComments.length)
        inString = false
        escaped = false
        i = 0
        val m = cleanComments.length
        while (i < m) {
            val c = cleanComments[i]
            if (inString) {
                out.append(c)
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') inString = false
                i++
                continue
            }
            if (c == '"') {
                inString = true
                out.append(c)
                i++
                continue
            }
            if (c == ',') {
                var lookahead = i + 1
                while (lookahead < m && cleanComments[lookahead].isWhitespace()) {
                    lookahead++
                }
                if (lookahead < m && (cleanComments[lookahead] == '}' || cleanComments[lookahead] == ']')) {
                    i++
                    continue
                }
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    /**
     * 提取图片伪装接口中 "**" 标记后的 Base64 配置体
     */
    private fun decodeStegoAfterDoubleStar(bytes: ByteArray): String? {
        val star = '*'.code.toByte()
        // 从后向前查找最后一个 "**" 标记，避免前半段 PNG/JPG 二进制偶然出现 "**"
        var pos = -1
        for (i in bytes.size - 2 downTo 0) {
            if (bytes[i] == star && bytes[i + 1] == star) {
                pos = i + 2
                break
            }
        }
        if (pos < 0 || pos >= bytes.size) return null
        val tail = String(bytes, pos, bytes.size - pos, StandardCharsets.US_ASCII)
            .trim()
            .replace("\n", "")
            .replace("\r", "")
        if (tail.length < 8) return null
        return decodePureBase64(tail)
    }

    private fun decodePureBase64(candidate: String): String? {
        val trimmed = candidate.trim().replace("\n", "").replace("\r", "")
        if (trimmed.length < 16 || trimmed.startsWith("{") || trimmed.startsWith("<")) return null
        return try {
            val decoded = Base64.getDecoder().decode(trimmed)
            String(decoded, StandardCharsets.UTF_8)
        } catch (_: Exception) {
            try {
                val decoded = Base64.getUrlDecoder().decode(trimmed)
                String(decoded, StandardCharsets.UTF_8)
            } catch (_: Exception) {
                null
            }
        }
    }

    /**
     * 解密 CatVod / 影视仓标准 2423 ($#key#$cipher+iv) AES-128-CBC Hex 密文
     */
    private fun decryptCatVodAesHex(hexInput: String): String? {
        return try {
            val cleanHex = hexInput.trim().lowercase()
            val prefixMarker = "2423" // "$#"
            val suffixMarker = "2324" // "#$"
            if (!cleanHex.startsWith(prefixMarker) || cleanHex.length < 40) return null

            val keyEnd = cleanHex.indexOf(suffixMarker, startIndex = 4)
            if (keyEnd < 4) return null

            val keyHex = cleanHex.substring(4, keyEnd)
            val keyStr = String(hexToBytes(keyHex), StandardCharsets.UTF_8).padEnd(16, '0').take(16)

            val payloadAndIvLen = cleanHex.length - (keyEnd + 4)
            // AES-CBC 密文必为 16 字节(32 hex)整数倍：余数为 26 代表标准 13 位时间戳 IV，余数为 0 代表完整 16 字节 IV
            val ivHexLen = when {
                payloadAndIvLen > 26 && payloadAndIvLen % 32 == 26 -> 26
                payloadAndIvLen > 32 && payloadAndIvLen % 32 == 0 -> 32
                else -> return null
            }
            val ivHex = cleanHex.takeLast(ivHexLen)
            val ivStr = String(hexToBytes(ivHex), StandardCharsets.UTF_8).padEnd(16, '0').take(16)
            val cipherHex = cleanHex.substring(keyEnd + 4, cleanHex.length - ivHexLen)

            val cipherBytes = hexToBytes(cipherHex)
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            val secretKey = SecretKeySpec(keyStr.toByteArray(StandardCharsets.UTF_8), "AES")
            val ivSpec = IvParameterSpec(ivStr.toByteArray(StandardCharsets.UTF_8))
            cipher.init(Cipher.DECRYPT_MODE, secretKey, ivSpec)
            String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    private fun hexToBytes(hex: String): ByteArray {
        val len = hex.length
        require(len % 2 == 0) { "Odd hex length" }
        val data = ByteArray(len / 2)
        var i = 0
        while (i < len) {
            val hi = Character.digit(hex[i], 16)
            val lo = Character.digit(hex[i + 1], 16)
            require(hi >= 0 && lo >= 0) { "Invalid hex char" }
            data[i / 2] = ((hi shl 4) + lo).toByte()
            i += 2
        }
        return data
    }
}
