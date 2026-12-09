package com.silver.camera.data

import com.silver.camera.model.CurvePoint
import com.silver.camera.model.DngDevelopRecipe
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayOutputStream
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory

class DngParseException(message: String) : Exception(message)

/**
 * Pure-Kotlin streaming XMP packet extractor & Adobe Camera Raw / Lightroom PV2012 parser.
 * Streams large .dng files in 64KB chunks without loading the full binary into memory.
 */
object DngXmpParser {

    private const val CHUNK_SIZE = 64 * 1024
    private const val MAX_XMP_BYTES = 2 * 1024 * 1024
    private val START_MARKER = "<x:xmpmeta".toByteArray(Charsets.UTF_8)
    private val END_MARKER = "</x:xmpmeta>".toByteArray(Charsets.UTF_8)
    private val ALT_START_MARKER = "<rdf:RDF".toByteArray(Charsets.UTF_8)
    private val ALT_END_MARKER = "</rdf:RDF>".toByteArray(Charsets.UTF_8)

    private val BAND_NAMES = listOf(
        "Red", "Orange", "Yellow", "Green", "Aqua", "Blue", "Purple", "Magenta",
    )

    fun parseFromStream(inputStream: InputStream): DngDevelopRecipe {
        val xml = extractXmpXml(inputStream)
        return parseRecipeFromXmp(xml)
    }

    fun extractXmpXml(inputStream: InputStream): String {
        val tailLen = maxOf(START_MARKER.size, END_MARKER.size, ALT_START_MARKER.size, ALT_END_MARKER.size) + 16
        val buf = ByteArray(CHUNK_SIZE)
        var carry = ByteArray(0)
        var capturing = false
        var endMarker: ByteArray = END_MARKER
        val packet = ByteArrayOutputStream()

        while (true) {
            val read = inputStream.read(buf)
            if (read <= 0) break

            val combined = ByteArray(carry.size + read)
            System.arraycopy(carry, 0, combined, 0, carry.size)
            System.arraycopy(buf, 0, combined, carry.size, read)

            if (!capturing) {
                var startIdx = indexOfBytes(combined, START_MARKER)
                if (startIdx >= 0) {
                    endMarker = END_MARKER
                } else {
                    startIdx = indexOfBytes(combined, ALT_START_MARKER)
                    if (startIdx >= 0) {
                        endMarker = ALT_END_MARKER
                    }
                }

                if (startIdx >= 0) {
                    capturing = true
                    val endIdx = indexOfBytes(combined, endMarker, startIdx)
                    if (endIdx >= 0) {
                        val sliceLen = (endIdx + endMarker.size) - startIdx
                        if (sliceLen > MAX_XMP_BYTES) {
                            throw DngParseException("XMP metadata exceeds 2MB limit.")
                        }
                        packet.write(combined, startIdx, sliceLen)
                        return packet.toString(Charsets.UTF_8.name())
                    } else {
                        val rem = combined.size - startIdx
                        if (rem > MAX_XMP_BYTES) {
                            throw DngParseException("XMP metadata exceeds 2MB limit.")
                        }
                        packet.write(combined, startIdx, rem)
                        carry = ByteArray(0)
                    }
                } else {
                    val keep = minOf(tailLen, combined.size)
                    carry = combined.copyOfRange(combined.size - keep, combined.size)
                }
            } else {
                val prevSize = packet.size()
                if (prevSize + read > MAX_XMP_BYTES) {
                    throw DngParseException("XMP metadata exceeds 2MB limit.")
                }
                packet.write(buf, 0, read)
                val full = packet.toByteArray()
                val searchFrom = (prevSize - endMarker.size).coerceAtLeast(0)
                val endIdx = indexOfBytes(full, endMarker, searchFrom)
                if (endIdx >= 0) {
                    return String(full, 0, endIdx + endMarker.size, Charsets.UTF_8)
                }
            }
        }

        throw DngParseException(
            "No Lightroom / Camera Raw XMP edits found in this file. Export an edited DNG or XMP preset from Lightroom.",
        )
    }

    fun parseRecipeFromXmp(xmpXml: String): DngDevelopRecipe {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isValidating = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val doc = runCatching {
            factory.newDocumentBuilder().parse(xmpXml.byteInputStream(Charsets.UTF_8))
        }.getOrElse {
            throw DngParseException("Invalid XMP metadata in file.")
        }

        val attrs = linkedMapOf<String, String>()
        val seqs = linkedMapOf<String, List<String>>()

        fun walk(node: Node) {
            if (node.nodeType == Node.ELEMENT_NODE) {
                val elem = node as Element
                val named = elem.attributes
                for (i in 0 until named.length) {
                    val attr = named.item(i)
                    val key = stripPrefix(attr.nodeName)
                    if (attr.nodeName.startsWith("crs:") || key in KNOWN_CRS_KEYS) {
                        attrs[key] = attr.nodeValue
                    }
                }
                val tagKey = stripPrefix(elem.tagName)
                if (elem.tagName.startsWith("crs:") || tagKey in KNOWN_CRS_KEYS) {
                    val items = extractRdfSeqItems(elem)
                    if (items.isNotEmpty()) {
                        seqs[tagKey] = items
                    } else {
                        val txt = elem.textContent?.trim().orEmpty()
                        if (txt.isNotEmpty() && !hasElementChildren(elem)) {
                            attrs[tagKey] = txt
                        }
                    }
                }
            }
            val children = node.childNodes
            for (i in 0 until children.length) {
                walk(children.item(i))
            }
        }
        walk(doc.documentElement)

        fun num(key: String, vararg fallbacks: String): Float? {
            attrs[key]?.toFloatOrNull()?.let { return it }
            for (fb in fallbacks) {
                attrs[fb]?.toFloatOrNull()?.let { return it }
            }
            return null
        }

        val exposureEv = num("Exposure2012", "Exposure") ?: 0f
        val contrast = num("Contrast2012", "Contrast") ?: 0f
        val highlights = num("Highlights2012", "HighlightRecovery") ?: 0f
        val shadows = num("Shadows2012", "FillLight") ?: 0f
        val whites = num("Whites2012") ?: 0f
        val blacks = num("Blacks2012", "Shadows") ?: 0f
        val vibrance = num("Vibrance") ?: 0f
        val saturation = num("Saturation") ?: 0f

        val wbTag = attrs["WhiteBalance"]
        val tempKelvin = attrs["Temperature"]?.toFloatOrNull()?.toInt()?.coerceIn(2000, 15000)
        val tint = num("Tint") ?: 0f
        val convertToGrayscale = attrs["ConvertToGrayscale"]?.equals("True", ignoreCase = true) == true

        val grayMixer = BAND_NAMES.map { band -> num("GrayMixer$band") ?: 0f }
        val hslHue = BAND_NAMES.map { band -> num("HueAdjustment$band") ?: 0f }
        val hslSat = BAND_NAMES.map { band -> num("SaturationAdjustment$band") ?: 0f }
        val hslLum = BAND_NAMES.map { band -> num("LuminanceAdjustment$band") ?: 0f }

        val masterCurve = parseCurvePoints(seqs["ToneCurvePV2012"] ?: seqs["ToneCurve"])
        val redCurve = parseCurvePoints(seqs["ToneCurvePV2012Red"] ?: seqs["ToneCurveRed"])
        val greenCurve = parseCurvePoints(seqs["ToneCurvePV2012Green"] ?: seqs["ToneCurveGreen"])
        val blueCurve = parseCurvePoints(seqs["ToneCurvePV2012Blue"] ?: seqs["ToneCurveBlue"])

        val shadowHue = num("SplitToningShadowHue", "ColorGradeShadowHue") ?: 0f
        val shadowSat = num("SplitToningShadowSaturation", "ColorGradeShadowSat") ?: 0f
        val midtoneHue = num("ColorGradeMidtoneHue") ?: 0f
        val midtoneSat = num("ColorGradeMidtoneSat") ?: 0f
        val highlightHue = num("SplitToningHighlightHue", "ColorGradeHighlightHue") ?: 0f
        val highlightSat = num("SplitToningHighlightSaturation", "ColorGradeHighlightSat") ?: 0f
        val balance = num("SplitToningBalance", "ColorGradeBlending") ?: 0f

        val vignetteAmount = num("PostCropVignetteAmount", "VignetteAmount") ?: 0f
        val vignetteMidpoint = num("PostCropVignetteMidpoint", "VignetteMidpoint") ?: 50f
        val grainAmount = num("GrainAmount")
        val grainSize = num("GrainSize")

        val hasAnyDevelopTag = attrs.keys.any { it in MEANINGFUL_DEVELOP_KEYS } ||
            seqs.keys.any { it in MEANINGFUL_DEVELOP_KEYS }

        if (!hasAnyDevelopTag) {
            throw DngParseException(
                "No Lightroom / Camera Raw edits found in this file. Export an edited DNG or XMP preset from Lightroom.",
            )
        }

        return DngDevelopRecipe(
            exposureEv = exposureEv,
            contrast = contrast,
            highlights = highlights,
            shadows = shadows,
            whites = whites,
            blacks = blacks,
            vibrance = vibrance,
            saturation = saturation,
            whiteBalanceTag = wbTag,
            temperatureKelvin = tempKelvin,
            tint = tint,
            convertToGrayscale = convertToGrayscale,
            grayMixer = grayMixer,
            masterCurve = masterCurve,
            redCurve = redCurve,
            greenCurve = greenCurve,
            blueCurve = blueCurve,
            hslHue = hslHue,
            hslSat = hslSat,
            hslLum = hslLum,
            shadowHue = shadowHue,
            shadowSat = shadowSat,
            midtoneHue = midtoneHue,
            midtoneSat = midtoneSat,
            highlightHue = highlightHue,
            highlightSat = highlightSat,
            balance = balance,
            vignetteAmount = vignetteAmount,
            vignetteMidpoint = vignetteMidpoint,
            grainAmount = grainAmount,
            grainSize = grainSize,
        )
    }

    fun suggestFilterNames(fileName: String?): Pair<String, String> {
        val base = (fileName ?: "Custom Film")
            .substringAfterLast('/')
            .replace(Regex("\\.(dng|xmp)$", RegexOption.IGNORE_CASE), "")
            .replace('_', ' ')
            .replace('-', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifEmpty { "Custom Film" }

        val displayName = base.take(22).trim()
        val words = displayName.split(' ').filter { it.isNotBlank() }
        val shortLabel = when {
            words.size == 1 && words[0].length <= 5 -> words[0].uppercase()
            words.any { it.all(Char::isDigit) } -> {
                val numWord = words.first { it.all(Char::isDigit) }
                numWord.take(5)
            }
            words.size >= 2 -> words.take(3).joinToString("") { it.first().uppercaseChar().toString() }
            else -> displayName.take(4).uppercase()
        }.ifEmpty { "FILM" }

        return displayName to shortLabel
    }

    private fun parseCurvePoints(rawItems: List<String>?): List<CurvePoint> {
        if (rawItems.isNullOrEmpty()) return emptyList()
        val parsed = rawItems.mapNotNull { item ->
            val parts = item.split(',').mapNotNull { it.trim().toFloatOrNull() }
            if (parts.size >= 2) {
                CurvePoint(
                    x = (parts[0] / 255f).coerceIn(0f, 1f),
                    y = (parts[1] / 255f).coerceIn(0f, 1f),
                )
            } else {
                null
            }
        }.sortedBy { it.x }

        if (parsed.size < 2) return emptyList()
        // Deduplicate identical x coordinates
        val deduped = mutableListOf<CurvePoint>()
        for (pt in parsed) {
            if (deduped.isEmpty() || kotlin.math.abs(pt.x - deduped.last().x) > 0.0005f) {
                deduped.add(pt)
            } else {
                deduped[deduped.lastIndex] = pt
            }
        }
        return if (deduped.size >= 2) deduped else emptyList()
    }

    private fun extractRdfSeqItems(elem: Element): List<String> {
        val result = mutableListOf<String>()
        val liNodes = elem.getElementsByTagName("rdf:li")
        for (i in 0 until liNodes.length) {
            val txt = liNodes.item(i).textContent?.trim().orEmpty()
            if (txt.isNotEmpty()) result.add(txt)
        }
        return result
    }

    private fun hasElementChildren(elem: Element): Boolean {
        val children = elem.childNodes
        for (i in 0 until children.length) {
            if (children.item(i).nodeType == Node.ELEMENT_NODE) return true
        }
        return false
    }

    private fun stripPrefix(name: String): String = name.substringAfter(':')

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray, fromIndex: Int = 0): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        val limit = haystack.size - needle.size
        var i = fromIndex.coerceAtLeast(0)
        while (i <= limit) {
            var j = 0
            while (j < needle.size && haystack[i + j] == needle[j]) {
                j++
            }
            if (j == needle.size) return i
            i++
        }
        return -1
    }

    private val KNOWN_CRS_KEYS = setOf(
        "Exposure2012", "Exposure", "Contrast2012", "Contrast", "Highlights2012", "Shadows2012",
        "Whites2012", "Blacks2012", "Vibrance", "Saturation", "ConvertToGrayscale",
        "WhiteBalance", "Temperature", "Tint",
        "ToneCurvePV2012", "ToneCurvePV2012Red", "ToneCurvePV2012Green", "ToneCurvePV2012Blue",
        "ToneCurve", "ToneCurveRed", "ToneCurveGreen", "ToneCurveBlue",
        "PostCropVignetteAmount", "PostCropVignetteMidpoint", "GrainAmount", "GrainSize",
        "SplitToningShadowHue", "SplitToningShadowSaturation", "SplitToningHighlightHue",
        "SplitToningHighlightSaturation", "SplitToningBalance",
        "ColorGradeShadowHue", "ColorGradeShadowSat", "ColorGradeMidtoneHue",
        "ColorGradeMidtoneSat", "ColorGradeHighlightHue", "ColorGradeHighlightSat",
        "ColorGradeBlending",
    )

    private val MEANINGFUL_DEVELOP_KEYS = KNOWN_CRS_KEYS +
        BAND_NAMES.flatMap { band ->
            listOf(
                "HueAdjustment$band",
                "SaturationAdjustment$band",
                "LuminanceAdjustment$band",
                "GrayMixer$band",
            )
        }
}
