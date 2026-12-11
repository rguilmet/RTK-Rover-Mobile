package com.rtkrover.mobile.gis

import com.rtkrover.mobile.nav.GeodesicNavEngine
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.StringReader
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs
import org.xml.sax.InputSource

/**
 * Waypoint record aligned cleanly with `RTK_Rover` 19/20-column CSV and cadastral `poly_order`:
 * - `polyOrder > 0`: closed boundary polygon vertex in ascending order
 * - `polyOrder < 0`: dashed radial tie line connected to `boundary` vertex `tieToPolyOrder`
 * - `polyOrder == 0`: reference / control point (no auto polygon line)
 */
data class SurveyWaypoint(
  val csvIndex: Int,
  val label: String,
  val latitude: Double,
  val longitude: Double,
  val elevationM: Float? = null,
  val notes: String = "",
  val polyOrder: Int = csvIndex + 1,
  val isBoundary: Boolean = polyOrder > 0,
  val tieToPolyOrder: Int = if (polyOrder < 0) -polyOrder else 0,
  val timestamp: String = "",
  val posFix: String = "DESIGN",
  val samples: Int = 1,
  val hAccM: Float = 0f,
  val vAccM: Float = 0f,
  val hdgFix: String = "NONE",
  val sats: Int = 0,
  val trueHeadingDeg: Float = 0f
) {
  val isDerived: Boolean get() = label.startsWith("L") || notes.contains("<DERIVED>")
}

data class SurveyDataset(
  val name: String = "empty",
  val waypoints: List<SurveyWaypoint> = emptyList(),
  val fromRoverSd: Boolean = false
) {
  val boundaryVertices: List<SurveyWaypoint>
    get() = waypoints.filter { it.isBoundary && it.polyOrder > 0 }.sortedBy { it.polyOrder }

  val tiePoints: List<Pair<SurveyWaypoint, SurveyWaypoint>>
    get() {
      val byOrder = boundaryVertices.associateBy { it.polyOrder }
      return waypoints.mapNotNull { wp ->
        if (!wp.isBoundary && wp.tieToPolyOrder > 0) {
          byOrder[wp.tieToPolyOrder]?.let { target -> wp to target }
        } else null
      }
    }
}

/**
 * Lossless importers and exporters for Rover 19/20-column CSV, GeoJSON, KML, and AutoCAD DXF.
 */
object SurveyFileInterop {

  fun isSelectableWaypointCsv(filename: String): Boolean {
    val base = filename.trim().substringAfterLast('/').lowercase(Locale.US)
    if (!base.endsWith(".csv")) return false
    if (base == "survey_logged_pins.csv") return false
    if (base.startsWith("route_") || base.startsWith("rover_log")) return false
    return true
  }

  fun demoSampleDataset(): SurveyDataset {
    val cleanCsv = """
      label,latitude,longitude,elevation,poly_order,notes
      PIN_NW_01,42.36010000,-71.09420000,12.50,1,NW Corner Iron Pipe (Sample)
      PIN_NE_02,42.36045000,-71.09350000,13.10,2,NE Corner Rebar (Sample)
      PIN_SE_03,42.35980000,-71.09340000,11.80,3,SE Granite Monument (Sample)
      PIN_SW_04,42.35975000,-71.09415000,12.00,4,SW Corner Pin (Sample)
      TIE_OAK,42.36025000,-71.09432000,12.20,-1,Sample offset witness tie
    """.trimIndent()
    return parseCsv(cleanCsv, "sample_parcel.csv", fromRoverSd = false)
  }

  fun parseCsv(text: String, name: String = "waypoints.csv", fromRoverSd: Boolean = false): SurveyDataset {
    val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toList()
    if (lines.isEmpty()) return SurveyDataset(name, emptyList(), fromRoverSd)

    var first = true
    var colLabel = 0
    var colLat = 1
    var colLon = 2
    var colElev = 3
    var colNotes = 4
    var colPoly = -1
    var colTime = -1
    var colFix = -1
    var colHdgFix = -1
    var colHAcc = -1
    var colVAcc = -1
    var colSats = -1
    var colTrueHdg = -1
    var colSamples = -1

    val out = ArrayList<SurveyWaypoint>(lines.size)
    for (rawLine in lines) {
      val cols = splitCsvRow(rawLine)
      if (first) {
        first = false
        val low = rawLine.lowercase(Locale.US)
        val looksLikeHeader = low.contains("label") || low.contains("name") ||
          low.contains("lat") || low.contains("time")
        if (looksLikeHeader) {
          colElev = -1; colNotes = -1; colPoly = -1; colTime = -1; colFix = -1
          colHdgFix = -1; colHAcc = -1; colVAcc = -1; colSats = -1; colTrueHdg = -1; colSamples = -1
          cols.forEachIndexed { idx, col ->
            val h = col.lowercase(Locale.US)
            when {
              h.contains("label") || h.contains("name") -> colLabel = idx
              h.contains("lat") -> colLat = idx
              h.contains("lon") -> colLon = idx
              h.contains("elev") || h.contains("alt") || h.contains("height") -> colElev = idx
              h.contains("note") || h.contains("desc") -> colNotes = idx
              h.contains("poly") || h.contains("order") || h.contains("seq") -> colPoly = idx
              h.contains("time") -> colTime = idx
              h == "pos_fix" || h == "fix" -> colFix = idx
              h == "hdg_fix" -> colHdgFix = idx
              h == "h_acc_m" || h == "h_acc" -> colHAcc = idx
              h == "v_acc_m" || h == "v_acc" -> colVAcc = idx
              h == "sats" || h == "sv" -> colSats = idx
              h == "true_heading_deg" || h == "heading" -> colTrueHdg = idx
              h.contains("sample") -> colSamples = idx
            }
          }
          continue
        }
      }

      if (cols.size <= maxOf(colLabel, colLat, colLon)) continue
      val lbl = cols[colLabel].ifBlank { "WP_${out.size + 1}" }
      val lat = cols[colLat].toDoubleOrNull() ?: continue
      val lon = cols[colLon].toDoubleOrNull() ?: continue
      if (abs(lat) < 0.0001 && abs(lon) < 0.0001) continue

      val elev = if (colElev in cols.indices) cols[colElev].toFloatOrNull() else null
      val notes = if (colNotes in cols.indices) cols[colNotes] else ""
      val ts = if (colTime in cols.indices) cols[colTime] else ""
      val fix = if (colFix in cols.indices) cols[colFix].ifBlank { "DESIGN" } else "DESIGN"
      val hdgFix = if (colHdgFix in cols.indices) cols[colHdgFix].ifBlank { "NONE" } else "NONE"
      val hAccM = if (colHAcc in cols.indices) cols[colHAcc].toFloatOrNull() ?: 0f else 0f
      val vAccM = if (colVAcc in cols.indices) cols[colVAcc].toFloatOrNull() ?: 0f else 0f
      val sats = if (colSats in cols.indices) cols[colSats].toIntOrNull() ?: 0 else 0
      val trueHdgDeg = if (colTrueHdg in cols.indices) cols[colTrueHdg].toFloatOrNull() ?: 0f else 0f
      val samples = if (colSamples in cols.indices) cols[colSamples].toIntOrNull() ?: 1 else 1

      var polyOrder = out.size + 1
      var isBoundary = true
      var tieTo = 0
      if (colPoly in cols.indices && cols[colPoly].isNotBlank()) {
        val p = cols[colPoly].trim()
        when {
          p.startsWith("TIE:", ignoreCase = true) -> {
            val t = p.substring(4).toIntOrNull() ?: 1
            polyOrder = if (t > 0) -t else -1
            isBoundary = false
            tieTo = if (t > 0) t else 1
          }
          p.equals("TIE", ignoreCase = true) || p.equals("REF", ignoreCase = true) ||
            p.equals("CONTROL", ignoreCase = true) -> {
            polyOrder = 0
            isBoundary = false
            tieTo = 0
          }
          p.equals("PIN", ignoreCase = true) || p.equals("BOUNDARY", ignoreCase = true) -> {
            polyOrder = out.size + 1
            isBoundary = true
            tieTo = 0
          }
          else -> {
            val v = p.toIntOrNull() ?: 0
            polyOrder = v
            if (v > 0) {
              isBoundary = true; tieTo = 0
            } else if (v < 0) {
              isBoundary = false; tieTo = -v
            } else {
              isBoundary = false; tieTo = 0
            }
          }
        }
      }

      out.add(
        SurveyWaypoint(
          csvIndex = out.size,
          label = lbl,
          latitude = lat,
          longitude = lon,
          elevationM = elev,
          notes = notes,
          polyOrder = polyOrder,
          isBoundary = isBoundary,
          tieToPolyOrder = tieTo,
          timestamp = ts,
          posFix = fix,
          samples = samples,
          hAccM = hAccM,
          vAccM = vAccM,
          hdgFix = hdgFix,
          sats = sats,
          trueHeadingDeg = trueHdgDeg
        )
      )
    }
    return SurveyDataset(name, out, fromRoverSd)
  }

  fun exportRoverCsv(dataset: SurveyDataset): String = buildString {
    appendLine("timestamp,firmware_ver,label,latitude,longitude,elevation,pos_fix,hdg_fix,h_acc_m,v_acc_m,hdop,sats,slave_sats,diff_age_s,base_id,true_heading_deg,pole_tilt_deg,samples,notes,poly_order")
    for (wp in dataset.waypoints) {
      val elevStr = wp.elevationM?.let { String.format(Locale.US, "%.3f", it) } ?: "0.000"
      append(csvEscape(wp.timestamp)).append(',')
      append("mobile-0.4.0").append(',')
      append(csvEscape(wp.label)).append(',')
      append(String.format(Locale.US, "%.9f", wp.latitude)).append(',')
      append(String.format(Locale.US, "%.9f", wp.longitude)).append(',')
      append(elevStr).append(',')
      append(csvEscape(wp.posFix)).append(',')
      append(csvEscape(wp.hdgFix)).append(',')
      append(String.format(Locale.US, "%.3f", wp.hAccM)).append(',')
      append(String.format(Locale.US, "%.3f", wp.vAccM)).append(',')
      append("0.0").append(',')
      append(wp.sats).append(',')
      append("0,0.0,0,")
      append(String.format(Locale.US, "%.2f", wp.trueHeadingDeg)).append(',')
      append("0.00,")
      append(wp.samples).append(',')
      append(csvEscape(wp.notes)).append(',')
      append(wp.polyOrder).append('\n')
    }
  }

  fun exportGeoJson(dataset: SurveyDataset): String {
    val features = JSONArray()
    val boundary = dataset.boundaryVertices
    if (boundary.size >= 3) {
      val ring = JSONArray()
      for (v in boundary) {
        ring.put(JSONArray().put(v.longitude).put(v.latitude))
      }
      ring.put(JSONArray().put(boundary.first().longitude).put(boundary.first().latitude))
      features.put(
        JSONObject()
          .put("type", "Feature")
          .put("properties", JSONObject().put("kind", "boundary").put("name", dataset.name))
          .put("geometry", JSONObject().put("type", "Polygon").put("coordinates", JSONArray().put(ring)))
      )
    }
    for ((tie, target) in dataset.tiePoints) {
      val lineCoords = JSONArray()
        .put(JSONArray().put(tie.longitude).put(tie.latitude))
        .put(JSONArray().put(target.longitude).put(target.latitude))
      features.put(
        JSONObject()
          .put("type", "Feature")
          .put("properties", JSONObject().put("kind", "tie_line").put("from", tie.label).put("to", target.label))
          .put("geometry", JSONObject().put("type", "LineString").put("coordinates", lineCoords))
      )
    }
    for (wp in dataset.waypoints) {
      val coords = JSONArray().put(wp.longitude).put(wp.latitude)
      wp.elevationM?.let { coords.put(it.toDouble()) }
      val props = JSONObject()
        .put("label", wp.label)
        .put("poly_order", wp.polyOrder)
        .put("notes", wp.notes)
        .put("pos_fix", wp.posFix)
        .put("h_acc_m", wp.hAccM.toDouble())
      features.put(
        JSONObject()
          .put("type", "Feature")
          .put("properties", props)
          .put("geometry", JSONObject().put("type", "Point").put("coordinates", coords))
      )
    }
    return JSONObject().put("type", "FeatureCollection").put("features", features).toString(2)
  }

  fun parseGeoJson(jsonStr: String, name: String = "parcel.geojson"): SurveyDataset {
    val root = JSONObject(jsonStr)
    val feats = root.optJSONArray("features") ?: JSONArray()
    val pointOut = ArrayList<SurveyWaypoint>()
    val fallbackOut = ArrayList<SurveyWaypoint>()

    for (i in 0 until feats.length()) {
      val f = feats.optJSONObject(i) ?: continue
      val geom = f.optJSONObject("geometry") ?: continue
      val props = f.optJSONObject("properties") ?: JSONObject()
      val gType = geom.optString("type")
      if (gType == "Point") {
        val c = geom.optJSONArray("coordinates") ?: continue
        if (c.length() < 2) continue
        val lon = c.getDouble(0)
        val lat = c.getDouble(1)
        val elev = if (c.length() >= 3) c.getDouble(2).toFloat() else null
        val label = props.optString("label").ifBlank { props.optString("name").ifBlank { "PT_${pointOut.size + 1}" } }
        val poly = if (props.has("poly_order")) props.optInt("poly_order") else pointOut.size + 1
        val posFix = props.optString("pos_fix").ifBlank { "DESIGN" }
        val hAccM = if (props.has("h_acc_m")) props.optDouble("h_acc_m", 0.0).toFloat() else 0f
        pointOut.add(
          SurveyWaypoint(
            csvIndex = pointOut.size,
            label = label,
            latitude = lat,
            longitude = lon,
            elevationM = elev,
            notes = props.optString("notes"),
            polyOrder = poly,
            isBoundary = poly > 0,
            tieToPolyOrder = if (poly < 0) -poly else 0,
            posFix = posFix,
            hAccM = hAccM
          )
        )
      } else if ((gType == "Polygon" || gType == "LineString") && fallbackOut.isEmpty()) {
        val ring = if (gType == "Polygon") geom.optJSONArray("coordinates")?.optJSONArray(0) else geom.optJSONArray("coordinates")
        if (ring != null) {
          val maxIdx = if (gType == "Polygon" && ring.length() > 1) ring.length() - 1 else ring.length()
          for (j in 0 until maxIdx) {
            val pt = ring.optJSONArray(j) ?: continue
            if (pt.length() < 2) continue
            fallbackOut.add(
              SurveyWaypoint(
                csvIndex = fallbackOut.size,
                label = "V_${j + 1}",
                latitude = pt.getDouble(1),
                longitude = pt.getDouble(0),
                polyOrder = j + 1,
                isBoundary = true
              )
            )
          }
        }
      }
    }
    return SurveyDataset(name, if (pointOut.isNotEmpty()) pointOut else fallbackOut)
  }

  fun exportKml(dataset: SurveyDataset): String = buildString {
    appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
    appendLine("""<kml xmlns="http://www.opengis.net/kml/2.2">""")
    appendLine("<Document>")
    appendLine("  <name>${xmlEscape(dataset.name)}</name>")
    for (wp in dataset.waypoints) {
      val alt = wp.elevationM?.let { String.format(Locale.US, "%.3f", it) } ?: "0"
      appendLine("  <Placemark>")
      appendLine("    <name>${xmlEscape(wp.label)}</name>")
      val desc = "poly_order=${wp.polyOrder}${if (wp.notes.isNotBlank()) "; ${wp.notes}" else ""}"
      appendLine("    <description>${xmlEscape(desc)}</description>")
      appendLine("    <Point><coordinates>${String.format(Locale.US, "%.9f,%.9f,%s", wp.longitude, wp.latitude, alt)}</coordinates></Point>")
      appendLine("  </Placemark>")
    }
    val boundary = dataset.boundaryVertices
    if (boundary.size >= 2) {
      appendLine("  <Placemark>")
      appendLine("    <name>${xmlEscape(dataset.name)} Boundary</name>")
      appendLine("    <LineString><tessellate>1</tessellate><coordinates>")
      for (v in boundary) {
        appendLine("      ${String.format(Locale.US, "%.9f,%.9f,0", v.longitude, v.latitude)}")
      }
      if (boundary.size >= 3) {
        val f = boundary.first()
        appendLine("      ${String.format(Locale.US, "%.9f,%.9f,0", f.longitude, f.latitude)}")
      }
      appendLine("    </coordinates></LineString>")
      appendLine("  </Placemark>")
    }
    appendLine("</Document>")
    appendLine("</kml>")
  }

  fun parseKml(kmlText: String, name: String = "parcel.kml"): SurveyDataset {
    val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
      .parse(InputSource(StringReader(kmlText)))
    val placemarks = doc.getElementsByTagName("Placemark")
    val out = ArrayList<SurveyWaypoint>()
    for (i in 0 until placemarks.length) {
      val pm = placemarks.item(i) as? Element ?: continue
      val ptNodes = pm.getElementsByTagName("Point")
      if (ptNodes.length == 0) continue
      val ptElem = ptNodes.item(0) as? Element ?: continue
      val coordStr = ptElem.getElementsByTagName("coordinates").item(0)?.textContent?.trim() ?: continue
      val parts = coordStr.split(Regex("\\s+")).firstOrNull()?.split(",") ?: continue
      if (parts.size < 2) continue
      val lon = parts[0].toDoubleOrNull() ?: continue
      val lat = parts[1].toDoubleOrNull() ?: continue
      val elev = parts.getOrNull(2)?.toFloatOrNull()
      val pmName = pm.getElementsByTagName("name").item(0)?.textContent?.trim().orEmpty()
      val pmDesc = pm.getElementsByTagName("description").item(0)?.textContent?.trim().orEmpty()
      val polyMatch = Regex("poly_order=(-?\\d+)").find(pmDesc)
      val poly = polyMatch?.groupValues?.get(1)?.toIntOrNull() ?: (out.size + 1)
      val notes = pmDesc.replace(Regex("poly_order=-?\\d+;?\\s*"), "")
      out.add(
        SurveyWaypoint(
          csvIndex = out.size,
          label = pmName.ifBlank { "KML_${out.size + 1}" },
          latitude = lat,
          longitude = lon,
          elevationM = elev,
          notes = notes,
          polyOrder = poly,
          isBoundary = poly > 0,
          tieToPolyOrder = if (poly < 0) -poly else 0
        )
      )
    }
    return SurveyDataset(name, out)
  }

  /**
   * AutoCAD R2000-compatible ASCII DXF export in local ENU meters anchored at dataset centroid.
   * Stores origin WGS84 coordinates in `999` comments for lossless round-trip re-import.
   */
  fun exportDxf(dataset: SurveyDataset): String {
    if (dataset.waypoints.isEmpty()) return "0\nSECTION\n2\nENTITIES\n0\nENDSEC\n0\nEOF\n"
    val refLat = dataset.waypoints.map { it.latitude }.average()
    val refLon = dataset.waypoints.map { it.longitude }.average()

    return buildString {
      appendLine("999")
      appendLine(String.format(Locale.US, "FICP_ENU_ORIGIN:%.9f,%.9f", refLat, refLon))
      appendLine("0\nSECTION\n2\nHEADER\n9\n\$INSUNITS\n70\n6\n0\nENDSEC")
      appendLine("0\nSECTION\n2\nTABLES\n0\nTABLE\n2\nLAYER")
      for ((layer, color) in listOf("BOUNDARY" to 3, "TIE_LINES" to 4, "PINS" to 2, "LABELS" to 7)) {
        appendLine("0\nLAYER\n2\n$layer\n70\n0\n62\n$color\n6\nCONTINUOUS")
      }
      appendLine("0\nENDTAB\n0\nENDSEC")
      appendLine("0\nSECTION\n2\nENTITIES")

      val boundary = dataset.boundaryVertices
      if (boundary.size >= 2) {
        appendLine("0\nLWPOLYLINE\n8\nBOUNDARY\n90\n${boundary.size}\n70\n${if (boundary.size >= 3) 1 else 0}")
        for (v in boundary) {
          val (e, n) = GeodesicNavEngine.latLonToLocalEnuMeters(refLat, refLon, v.latitude, v.longitude)
          appendLine(String.format(Locale.US, "10\n%.4f\n20\n%.4f", e, n))
        }
      }
      for ((tie, target) in dataset.tiePoints) {
        val (e1, n1) = GeodesicNavEngine.latLonToLocalEnuMeters(refLat, refLon, tie.latitude, tie.longitude)
        val (e2, n2) = GeodesicNavEngine.latLonToLocalEnuMeters(refLat, refLon, target.latitude, target.longitude)
        appendLine(String.format(Locale.US, "0\nLINE\n8\nTIE_LINES\n10\n%.4f\n20\n%.4f\n11\n%.4f\n21\n%.4f", e1, n1, e2, n2))
      }
      for (wp in dataset.waypoints) {
        val (e, n) = GeodesicNavEngine.latLonToLocalEnuMeters(refLat, refLon, wp.latitude, wp.longitude)
        val z = wp.elevationM ?: 0f
        appendLine(String.format(Locale.US, "0\nPOINT\n8\nPINS\n10\n%.4f\n20\n%.4f\n30\n%.3f", e, n, z))
        appendLine(String.format(Locale.US, "0\nTEXT\n8\nLABELS\n10\n%.4f\n20\n%.4f\n40\n1.0\n1\n%s", e + 0.4, n + 0.4, wp.label))
      }
      appendLine("0\nENDSEC\n0\nEOF")
    }
  }

  fun parseDxf(
    dxfText: String,
    name: String = "parcel.dxf",
    fallbackOriginLat: Double? = null,
    fallbackOriginLon: Double? = null
  ): SurveyDataset {
    val lines = dxfText.lineSequence().map { it.trimEnd() }.toList()
    var originLat = fallbackOriginLat
    var originLon = fallbackOriginLon
    for (i in 0 until lines.size - 1) {
      if (lines[i].trim() == "999" && lines[i + 1].trim().startsWith("FICP_ENU_ORIGIN:")) {
        val parts = lines[i + 1].trim().removePrefix("FICP_ENU_ORIGIN:").split(",")
        originLat = parts.getOrNull(0)?.toDoubleOrNull()
        originLon = parts.getOrNull(1)?.toDoubleOrNull()
      }
    }
    if (originLat == null || originLon == null) return SurveyDataset(name, emptyList())

    val out = ArrayList<SurveyWaypoint>()
    val polyEnu = ArrayList<Pair<Double, Double>>()
    val labels = ArrayList<Pair<Pair<Double, Double>, String>>()
    var curEntity = ""
    var curX = 0.0
    var curY = 0.0
    var curZ = 0f
    var curText = ""
    var inEntities = false

    fun flushEntity() {
      when (curEntity) {
        "POINT" -> {
          val (lat, lon) = GeodesicNavEngine.localEnuMetersToLatLon(originLat, originLon, curX, curY)
          out.add(
            SurveyWaypoint(
              csvIndex = out.size,
              label = "DXF_${out.size + 1}",
              latitude = lat,
              longitude = lon,
              elevationM = curZ,
              polyOrder = out.size + 1
            )
          )
        }
        "TEXT" -> if (curText.isNotBlank()) {
          labels.add((curX to curY) to curText)
        }
      }
      curX = 0.0; curY = 0.0; curZ = 0f; curText = ""
    }

    var idx = 0
    while (idx + 1 < lines.size) {
      val code = lines[idx].trim()
      val value = lines[idx + 1].trim()
      idx += 2
      if (code == "2" && value == "ENTITIES") inEntities = true
      if (!inEntities) continue
      if (code == "0") {
        flushEntity()
        curEntity = value
        if (value == "ENDSEC" || value == "EOF") break
      } else {
        when (code) {
          "10" -> {
            curX = value.toDoubleOrNull() ?: 0.0
          }
          "20" -> {
            curY = value.toDoubleOrNull() ?: 0.0
            if (curEntity == "LWPOLYLINE") polyEnu.add(curX to curY)
          }
          "30" -> curZ = value.toFloatOrNull() ?: 0f
          "1" -> curText = value
        }
      }
    }
    // If DXF only had LWPOLYLINE vertices without POINTs, materialize those vertices
    if (out.isEmpty() && polyEnu.isNotEmpty()) {
      for ((e, n) in polyEnu) {
        val (lat, lon) = GeodesicNavEngine.localEnuMetersToLatLon(originLat, originLon, e, n)
        out.add(SurveyWaypoint(out.size, "DXF_${out.size + 1}", lat, lon, polyOrder = out.size + 1))
      }
    }
    // Attach matching TEXT labels to nearest waypoint within 5m
    val matched = out.map { wp ->
      val (we, wn) = GeodesicNavEngine.latLonToLocalEnuMeters(originLat, originLon, wp.latitude, wp.longitude)
      val best = labels.minByOrNull { (pt, _) ->
        val de = pt.first - we
        val dn = pt.second - wn
        de * de + dn * dn
      }
      if (best != null) {
        val de = best.first.first - we
        val dn = best.first.second - wn
        if (de * de + dn * dn < 25.0) wp.copy(label = best.second) else wp
      } else wp
    }
    return SurveyDataset(name, matched)
  }

  private fun splitCsvRow(line: String): List<String> {
    val cols = ArrayList<String>(20)
    val sb = StringBuilder()
    var inQuotes = false
    for (ch in line) {
      when {
        ch == '"' -> inQuotes = !inQuotes
        ch == ',' && !inQuotes -> {
          cols.add(sb.toString().trim())
          sb.setLength(0)
        }
        else -> sb.append(ch)
      }
    }
    cols.add(sb.toString().trim())
    return cols
  }

  private fun csvEscape(s: String): String =
    if (s.contains(',') || s.contains('"') || s.contains('\n')) {
      "\"${s.replace("\"", "\"\"")}\""
    } else s

  private fun xmlEscape(s: String): String =
    s.replace("&", "&amp;")
      .replace("<", "&lt;")
      .replace(">", "&gt;")
      .replace("\"", "&quot;")
}
