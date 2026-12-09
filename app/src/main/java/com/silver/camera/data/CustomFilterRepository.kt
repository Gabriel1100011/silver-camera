package com.silver.camera.data

import android.content.Context
import com.silver.camera.model.CurvePoint
import com.silver.camera.model.CustomFilmFilter
import com.silver.camera.model.CustomWbTarget
import com.silver.camera.model.DngDevelopRecipe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class CustomFilterRepository(private val context: Context) {

    private val storageFile: File
        get() = File(context.filesDir, "custom_film_filters.json")

    suspend fun loadFilters(): List<CustomFilmFilter> = withContext(Dispatchers.IO) {
        val file = storageFile
        if (!file.exists()) return@withContext emptyList()
        runCatching {
            val raw = file.readText(Charsets.UTF_8)
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(filterFromJson(obj))
                }
            }
        }.getOrElse { emptyList() }
    }

    suspend fun saveFilters(filters: List<CustomFilmFilter>) = withContext(Dispatchers.IO) {
        val arr = JSONArray()
        filters.forEach { arr.put(filterToJson(it)) }
        val tmp = File(context.filesDir, "custom_film_filters.json.tmp")
        tmp.writeText(arr.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(storageFile)) {
            storageFile.writeText(arr.toString(), Charsets.UTF_8)
            tmp.delete()
        }
    }

    private fun filterToJson(f: CustomFilmFilter): JSONObject = JSONObject().apply {
        put("id", f.id)
        put("displayName", f.displayName)
        put("shortLabel", f.shortLabel)
        put("accentColorArgb", f.accentColorArgb)
        put("wbTarget", f.wbTarget.name)
        if (f.fixedKelvin != null) put("fixedKelvin", f.fixedKelvin) else put("fixedKelvin", JSONObject.NULL)
        put("defaultHalation", f.defaultHalation)
        put("defaultGrainAmount", f.defaultGrainAmount.toDouble())
        put("defaultGrainSize", f.defaultGrainSize.toDouble())
        put("supportsBwFilters", f.supportsBwFilters)
        put("recipe", recipeToJson(f.recipe))
    }

    private fun filterFromJson(o: JSONObject): CustomFilmFilter {
        val wb = o.optString("wbTarget", CustomWbTarget.DAYLIGHT_5500K.name)
            .let { runCatching { CustomWbTarget.valueOf(it) }.getOrNull() }
            ?: CustomWbTarget.DAYLIGHT_5500K
        val kelvin = if (o.isNull("fixedKelvin")) null else o.optInt("fixedKelvin")
        return CustomFilmFilter(
            id = o.getString("id"),
            displayName = o.getString("displayName"),
            shortLabel = o.getString("shortLabel"),
            accentColorArgb = o.optLong("accentColorArgb", 0xFFE8B84BL),
            wbTarget = wb,
            fixedKelvin = kelvin,
            defaultHalation = o.optBoolean("defaultHalation", false),
            defaultGrainAmount = o.optDouble("defaultGrainAmount", 0.25).toFloat().coerceIn(0f, 1f),
            defaultGrainSize = o.optDouble("defaultGrainSize", 0.10).toFloat().coerceIn(0f, 1f),
            supportsBwFilters = o.optBoolean("supportsBwFilters", false),
            recipe = recipeFromJson(o.getJSONObject("recipe")),
        )
    }

    private fun recipeToJson(r: DngDevelopRecipe): JSONObject = JSONObject().apply {
        put("exposureEv", r.exposureEv.toDouble())
        put("contrast", r.contrast.toDouble())
        put("highlights", r.highlights.toDouble())
        put("shadows", r.shadows.toDouble())
        put("whites", r.whites.toDouble())
        put("blacks", r.blacks.toDouble())
        put("vibrance", r.vibrance.toDouble())
        put("saturation", r.saturation.toDouble())
        put("whiteBalanceTag", r.whiteBalanceTag ?: JSONObject.NULL)
        put("temperatureKelvin", r.temperatureKelvin ?: JSONObject.NULL)
        put("tint", r.tint.toDouble())
        put("convertToGrayscale", r.convertToGrayscale)
        put("grayMixer", floatListToJson(r.grayMixer))
        put("masterCurve", curveToJson(r.masterCurve))
        put("redCurve", curveToJson(r.redCurve))
        put("greenCurve", curveToJson(r.greenCurve))
        put("blueCurve", curveToJson(r.blueCurve))
        put("hslHue", floatListToJson(r.hslHue))
        put("hslSat", floatListToJson(r.hslSat))
        put("hslLum", floatListToJson(r.hslLum))
        put("shadowHue", r.shadowHue.toDouble())
        put("shadowSat", r.shadowSat.toDouble())
        put("midtoneHue", r.midtoneHue.toDouble())
        put("midtoneSat", r.midtoneSat.toDouble())
        put("highlightHue", r.highlightHue.toDouble())
        put("highlightSat", r.highlightSat.toDouble())
        put("balance", r.balance.toDouble())
        put("vignetteAmount", r.vignetteAmount.toDouble())
        put("vignetteMidpoint", r.vignetteMidpoint.toDouble())
        if (r.grainAmount != null) put("grainAmount", r.grainAmount.toDouble()) else put("grainAmount", JSONObject.NULL)
        if (r.grainSize != null) put("grainSize", r.grainSize.toDouble()) else put("grainSize", JSONObject.NULL)
    }

    private fun recipeFromJson(o: JSONObject): DngDevelopRecipe = DngDevelopRecipe(
        exposureEv = o.optDouble("exposureEv", 0.0).toFloat(),
        contrast = o.optDouble("contrast", 0.0).toFloat(),
        highlights = o.optDouble("highlights", 0.0).toFloat(),
        shadows = o.optDouble("shadows", 0.0).toFloat(),
        whites = o.optDouble("whites", 0.0).toFloat(),
        blacks = o.optDouble("blacks", 0.0).toFloat(),
        vibrance = o.optDouble("vibrance", 0.0).toFloat(),
        saturation = o.optDouble("saturation", 0.0).toFloat(),
        whiteBalanceTag = if (o.isNull("whiteBalanceTag")) null else o.optString("whiteBalanceTag"),
        temperatureKelvin = if (o.isNull("temperatureKelvin")) null else o.optInt("temperatureKelvin"),
        tint = o.optDouble("tint", 0.0).toFloat(),
        convertToGrayscale = o.optBoolean("convertToGrayscale", false),
        grayMixer = floatListFromJson(o.optJSONArray("grayMixer"), 8),
        masterCurve = curveFromJson(o.optJSONArray("masterCurve")),
        redCurve = curveFromJson(o.optJSONArray("redCurve")),
        greenCurve = curveFromJson(o.optJSONArray("greenCurve")),
        blueCurve = curveFromJson(o.optJSONArray("blueCurve")),
        hslHue = floatListFromJson(o.optJSONArray("hslHue"), 8),
        hslSat = floatListFromJson(o.optJSONArray("hslSat"), 8),
        hslLum = floatListFromJson(o.optJSONArray("hslLum"), 8),
        shadowHue = o.optDouble("shadowHue", 0.0).toFloat(),
        shadowSat = o.optDouble("shadowSat", 0.0).toFloat(),
        midtoneHue = o.optDouble("midtoneHue", 0.0).toFloat(),
        midtoneSat = o.optDouble("midtoneSat", 0.0).toFloat(),
        highlightHue = o.optDouble("highlightHue", 0.0).toFloat(),
        highlightSat = o.optDouble("highlightSat", 0.0).toFloat(),
        balance = o.optDouble("balance", 0.0).toFloat(),
        vignetteAmount = o.optDouble("vignetteAmount", 0.0).toFloat(),
        vignetteMidpoint = o.optDouble("vignetteMidpoint", 50.0).toFloat(),
        grainAmount = if (o.isNull("grainAmount")) null else o.optDouble("grainAmount").toFloat(),
        grainSize = if (o.isNull("grainSize")) null else o.optDouble("grainSize").toFloat(),
    )

    private fun floatListToJson(list: List<Float>): JSONArray = JSONArray().apply {
        list.forEach { put(it.toDouble()) }
    }

    private fun floatListFromJson(arr: JSONArray?, size: Int): List<Float> = List(size) { i ->
        arr?.optDouble(i, 0.0)?.toFloat() ?: 0f
    }

    private fun curveToJson(points: List<CurvePoint>): JSONArray = JSONArray().apply {
        points.forEach { pt ->
            put(JSONArray().apply {
                put(pt.x.toDouble())
                put(pt.y.toDouble())
            })
        }
    }

    private fun curveFromJson(arr: JSONArray?): List<CurvePoint> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val pair = arr.optJSONArray(i) ?: continue
                if (pair.length() >= 2) {
                    add(CurvePoint(pair.optDouble(0, 0.0).toFloat(), pair.optDouble(1, 0.0).toFloat()))
                }
            }
        }
    }
}
