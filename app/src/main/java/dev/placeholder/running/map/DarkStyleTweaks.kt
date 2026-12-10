package dev.placeholder.running.map

import android.util.Log
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.PropertyValue

/**
 * Brighter colours for OpenFreeMap's "dark" style (a Dark Matter fork). In the original, paths are
 * rgb(27,27,29) on a rgb(12,12,12) background, almost invisible outdoors. Paths and roads matter
 * most for running, so they get the strongest contrast; parks and water get a hint of colour.
 *
 * Applied at runtime after the style loads, so the style itself stays OpenFreeMap's.
 * Layer IDs are from https://tiles.openfreemap.org/styles/dark (checked 2026-11-24);
 * a missing layer is skipped with a log line, never a crash.
 */
object DarkStyleTweaks {
    private const val TAG = "DarkStyleTweaks"

    enum class Property { Background, Fill, FillOutline, Line, LineOpacity, Text, TextHalo }

    data class Tweak(val layerId: String, val property: Property, val value: String)

    private fun t(layer: String, property: Property, value: String) = Tweak(layer, property, value)

    val tweaks: List<Tweak> = buildList {
        add(t("background", Property.Background, "#161616"))
        add(t("landuse_residential", Property.Fill, "#1d1d1d"))
        // Green and blue tints, so parks and water are recognisable at a glance.
        add(t("landuse_park", Property.Fill, "#1f3324"))
        add(t("landcover_wood", Property.Fill, "#1f3324"))
        add(t("water", Property.Fill, "#1d3349"))
        add(t("waterway", Property.Line, "#2a4a6a"))
        add(t("water_name", Property.Text, "#7fa6cc"))
        add(t("water_name", Property.TextHalo, "#101010"))
        add(t("building", Property.Fill, "#262626"))
        add(t("building", Property.FillOutline, "#363636"))
        // Footpaths: visible but calm (#9a9a9a was too dominant). #7a7a7a is the darkest grey
        // that keeps at least 3:1 contrast on background, parks and residential areas.
        add(t("highway_path", Property.Line, "#7a7a7a"))
        add(t("highway_path", Property.LineOpacity, "1"))
        add(t("highway_minor", Property.Line, "#5c5c5c"))
        add(t("highway_major_casing", Property.Line, "#7a7a7a"))
        add(t("highway_major_inner", Property.Line, "#3e3e3e"))
        add(t("highway_major_subtle", Property.Line, "#3e3e3e"))
        add(t("highway_motorway_casing", Property.Line, "#8a8a8a"))
        add(t("highway_motorway_inner", Property.Line, "#474747"))
        add(t("highway_motorway_subtle", Property.Line, "#3e3e3e"))
        for (rail in listOf("railway", "railway_minor", "railway_transit")) add(t(rail, Property.Line, "#555555"))
        add(t("aeroway-taxiway", Property.Line, "#333333"))
        add(t("aeroway-runway-casing", Property.Line, "#555555"))
        add(t("highway_name_other", Property.Text, "#b8b8b8"))
        add(t("highway_name_other", Property.TextHalo, "#000000"))
        add(t("highway_name_motorway", Property.Text, "#c4c4c4"))
        for (place in listOf("place_other", "place_suburb", "place_village", "place_town", "place_city", "place_city_large")) {
            add(t(place, Property.Text, "#c8c8c8"))
            add(t(place, Property.TextHalo, "#000000"))
        }
    }

    /** Path width in px per zoom: about half the original (1 → 10 px from zoom 13 to 20). */
    val pathWidthStops = listOf(13f to 0.8f, 16f to 2f, 20f to 5f)

    fun applyTo(style: Style) {
        style.getLayer("highway_path")?.setProperties(
            PropertyFactory.lineWidth(
                Expression.interpolate(
                    Expression.exponential(1.2f),
                    Expression.zoom(),
                    *pathWidthStops.map { (zoom, width) -> Expression.stop(zoom, width) }.toTypedArray(),
                ),
            ),
        )
        for (tweak in tweaks) {
            val layer = style.getLayer(tweak.layerId)
            if (layer == null) {
                Log.w(TAG, "Layer '${tweak.layerId}' not in style; skipped")
                continue
            }
            layer.setProperties(tweak.toPropertyValue())
        }
    }

    private fun Tweak.toPropertyValue(): PropertyValue<*> = when (property) {
        Property.Background -> PropertyFactory.backgroundColor(value)
        Property.Fill -> PropertyFactory.fillColor(value)
        Property.FillOutline -> PropertyFactory.fillOutlineColor(value)
        Property.Line -> PropertyFactory.lineColor(value)
        Property.LineOpacity -> PropertyFactory.lineOpacity(value.toFloat())
        Property.Text -> PropertyFactory.textColor(value)
        Property.TextHalo -> PropertyFactory.textHaloColor(value)
    }
}
