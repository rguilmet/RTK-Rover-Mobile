package com.rtkrover.mobile.fieldbook

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToLong

data class SurveyedPinRecord(
  val id: Long = 0L,
  val timestampMs: Long,
  val label: String,
  val note: String,
  val latitude: Double,
  val longitude: Double,
  val heightM: Double,
  val hSigmaM: Float,
  val maxTiltDeg: Float,
  val samples: Int,
  val fixLabel: String,
  val rtcmSource: String,
  val hdgDeg: Float,
  val hdgSrc: String,
  val origin: String = "PHONE_LOG"
)

sealed interface SurveyResultEvent {
  data class InProgress(val pct: Int) : SurveyResultEvent
  data class Logged(
    val label: String,
    val latitude: Double,
    val longitude: Double,
    val hSigmaM: Float,
    val maxTiltDeg: Float,
    val samples: Int,
    val reason: String
  ) : SurveyResultEvent
  data class Aborted(val reason: String, val label: String) : SurveyResultEvent
}

/**
 * Rover `Tile 1` (`waypoint_survey_log.cpp`) aligned monument note tags, prefixes,
 * averaging durations, and Option A prefix sync (`<DERIVED>` stays sticky).
 */
object RoverSurveyPresets {
  val PREFIXES: List<String> = listOf(
    "<DERIVED>", "PIN", "PIPE", "MONUMENT", "STAKE",
    "CORNER", "FENCE", "TREE", "UTILITY", "WP"
  )

  val NOTE_TAGS: List<String> = listOf(
    "(No Tag)",
    "Found Iron Pipe",
    "Found Capped Rebar",
    "Found Stone Mon",
    "Found Mag Nail",
    "NO PIN - Search Pt",
    "NO PIN - Marked Spot",
    "Unknown Pin/Pipe",
    "Set Temp Flag",
    "Mag Anomaly Only",
    "Obstructed Sky",
    "Needs Verification"
  )

  val DURATIONS_S: List<Int> = listOf(1, 5, 10, 30)

  fun resolvePrefixForNoteTag(currentPrefix: String, noteTag: String): String {
    if (currentPrefix == "<DERIVED>") return "<DERIVED>"
    return when (noteTag) {
      "Found Iron Pipe" -> "PIPE"
      "Found Capped Rebar", "Found Mag Nail", "Unknown Pin/Pipe" -> "PIN"
      "Found Stone Mon" -> "MONUMENT"
      "Set Temp Flag" -> "STAKE"
      "NO PIN - Search Pt",
      "NO PIN - Marked Spot",
      "Mag Anomaly Only",
      "Obstructed Sky",
      "Needs Verification" -> "WP"
      else -> currentPrefix
    }
  }

  fun wireNoteForTag(noteTag: String, customNote: String): String {
    val custom = customNote.trim()
    if (custom.isNotEmpty()) return custom
    return if (noteTag == "(No Tag)") "" else noteTag
  }
}

/**
 * Pure Kotlin parser/formatter utilities for Rover `0xA1 EVT_ROVER_SURVEY_RESULT`,
 * Rover `/survey_logged_pins.csv` sync, and GeoJSON/CSV exports.
 */
object FieldBookInterop {
  fun parseSurveyResultEventJson(jsonText: String): SurveyResultEvent? = runCatching {
    val obj = JSONObject(jsonText)
    when (obj.optString("status")) {
      "in_progress" -> SurveyResultEvent.InProgress(obj.optInt("pct", 0).coerceIn(0, 100))
      "logged" -> {
        val lat = obj.optDouble("lat", Double.NaN)
        val lon = obj.optDouble("lon", Double.NaN)
        if (!lat.isFinite() || !lon.isFinite()) return null
        SurveyResultEvent.Logged(
          label = obj.optString("label", "").ifBlank { "P001" },
          latitude = lat,
          longitude = lon,
          hSigmaM = obj.optDouble("h_sigma_m", 0.0).toFloat(),
          maxTiltDeg = obj.optDouble("max_tilt_deg", 0.0).toFloat(),
          samples = obj.optInt("samples", 0),
          reason = obj.optString("reason", "OK")
        )
      }
      "aborted" -> SurveyResultEvent.Aborted(
        reason = obj.optString("reason", "ABORT"),
        label = obj.optString("label", "")
      )
      else -> null
    }
  }.getOrNull()

  fun exportCsv(pins: List<SurveyedPinRecord>): String = buildString {
    appendLine("timestamp_ms,label,note,latitude,longitude,height_m,h_sigma_m,max_tilt_deg,samples,fix_label,rtcm_source,hdg_deg,hdg_src,origin")
    for (p in pins) {
      val cleanNote = p.note.replace(',', ';').replace('\n', ' ').trim()
      val cleanLbl = p.label.replace(',', '_').trim()
      appendLine(
        String.format(
          Locale.US,
          "%d,%s,%s,%.8f,%.8f,%.4f,%.4f,%.2f,%d,%s,%s,%.2f,%s,%s",
          p.timestampMs,
          cleanLbl,
          cleanNote,
          p.latitude,
          p.longitude,
          p.heightM,
          p.hSigmaM,
          p.maxTiltDeg,
          p.samples,
          p.fixLabel,
          p.rtcmSource,
          p.hdgDeg,
          p.hdgSrc,
          p.origin
        )
      )
    }
  }

  fun exportGeoJson(pins: List<SurveyedPinRecord>): String {
    val root = JSONObject().put("type", "FeatureCollection")
    val features = JSONArray()
    for (p in pins) {
      val geom = JSONObject()
        .put("type", "Point")
        .put("coordinates", JSONArray().put(p.longitude).put(p.latitude).put(p.heightM))
      val props = JSONObject()
        .put("label", p.label)
        .put("note", p.note)
        .put("timestamp_ms", p.timestampMs)
        .put("h_sigma_m", p.hSigmaM.toDouble())
        .put("max_tilt_deg", p.maxTiltDeg.toDouble())
        .put("samples", p.samples)
        .put("fix_label", p.fixLabel)
        .put("rtcm_source", p.rtcmSource)
        .put("hdg_deg", p.hdgDeg.toDouble())
        .put("hdg_src", p.hdgSrc)
        .put("origin", p.origin)
      features.put(
        JSONObject()
          .put("type", "Feature")
          .put("geometry", geom)
          .put("properties", props)
      )
    }
    return root.put("features", features).toString(2)
  }

  fun parseRoverLoggedPinsCsv(csvText: String): List<SurveyedPinRecord> {
    val lines = csvText.lineSequence()
      .map { it.trim() }
      .filter { it.isNotEmpty() && !it.startsWith("#") }
      .toList()
    if (lines.isEmpty()) return emptyList()

    val headerCols = lines.first().split(',').map { it.trim().lowercase(Locale.US) }
    val hasHeader = headerCols.any { it == "lat" || it == "latitude" || it == "label" }
    val dataLines = if (hasHeader) lines.drop(1) else lines
    val idxLabel = headerCols.indexOfFirst { it == "label" || it == "name" }.let { if (hasHeader) it else 0 }
    val idxLat = headerCols.indexOfFirst { it == "lat" || it == "latitude" }.let { if (hasHeader) it else 1 }
    val idxLon = headerCols.indexOfFirst { it == "lon" || it == "longitude" }.let { if (hasHeader) it else 2 }
    val idxHgt = headerCols.indexOfFirst { it == "height" || it == "height_m" || it == "alt" || it == "alt_m" }
    val idxNote = headerCols.indexOfFirst { it == "note" || it == "notes" }
    val idxSigma = headerCols.indexOfFirst { it == "h_sigma_m" || it == "h_rms" || it == "h_rms_m" }
    val idxTilt = headerCols.indexOfFirst { it == "max_tilt_deg" || it == "tilt_deg" || it == "pole_tilt_deg" }
    val idxFix = headerCols.indexOfFirst { it == "fix" || it == "fix_label" }
    val idxSamples = headerCols.indexOfFirst { it == "samples" || it == "epochs" }
    val idxTs = headerCols.indexOfFirst { it == "timestamp_ms" }

    val out = mutableListOf<SurveyedPinRecord>()
    val fallbackTs = System.currentTimeMillis()
    dataLines.forEachIndexed { idx, line ->
      val c = line.split(',').map { it.trim() }
      val lat = c.getOrNull(if (idxLat >= 0) idxLat else 1)?.toDoubleOrNull() ?: return@forEachIndexed
      val lon = c.getOrNull(if (idxLon >= 0) idxLon else 2)?.toDoubleOrNull() ?: return@forEachIndexed
      if (!lat.isFinite() || !lon.isFinite()) return@forEachIndexed
      val lbl = c.getOrNull(if (idxLabel >= 0) idxLabel else 0)?.ifBlank { null } ?: "SD_${idx + 1}"
      out += SurveyedPinRecord(
        timestampMs = c.getOrNull(idxTs)?.toLongOrNull() ?: (fallbackTs - (dataLines.size - idx) * 1000L),
        label = lbl,
        note = c.getOrNull(idxNote).orEmpty(),
        latitude = lat,
        longitude = lon,
        heightM = c.getOrNull(idxHgt)?.toDoubleOrNull() ?: 0.0,
        hSigmaM = c.getOrNull(idxSigma)?.toFloatOrNull() ?: 0f,
        maxTiltDeg = c.getOrNull(idxTilt)?.toFloatOrNull() ?: 0f,
        samples = c.getOrNull(idxSamples)?.toIntOrNull() ?: 0,
        fixLabel = c.getOrNull(idxFix).orEmpty().ifBlank { "ROVER SD" },
        rtcmSource = "ROVER",
        hdgDeg = 0f,
        hdgSrc = "--",
        origin = "ROVER_SD"
      )
    }
    return out
  }
}

/**
 * WAL-backed SQLite persistence for surveyed monument pins so field logs survive app crashes,
 * process kills, or Rover battery swaps.
 */
class FieldBookStore(context: Context) : SQLiteOpenHelper(
  context.applicationContext,
  DB_NAME,
  null,
  DB_VERSION
) {
  companion object {
    private const val DB_NAME = "field_book.db"
    private const val DB_VERSION = 1
    private const val TABLE = "surveyed_pins"
  }

  override fun onConfigure(db: SQLiteDatabase) {
    super.onConfigure(db)
    db.enableWriteAheadLogging()
  }

  override fun onCreate(db: SQLiteDatabase) {
    db.execSQL(
      """
      CREATE TABLE IF NOT EXISTS $TABLE (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        timestamp_ms INTEGER NOT NULL,
        label TEXT NOT NULL,
        note TEXT NOT NULL,
        latitude REAL NOT NULL,
        longitude REAL NOT NULL,
        height_m REAL NOT NULL,
        h_sigma_m REAL NOT NULL,
        max_tilt_deg REAL NOT NULL,
        samples INTEGER NOT NULL,
        fix_label TEXT NOT NULL,
        rtcm_source TEXT NOT NULL,
        hdg_deg REAL NOT NULL,
        hdg_src TEXT NOT NULL,
        origin TEXT NOT NULL,
        dedup_key TEXT NOT NULL UNIQUE
      )
      """.trimIndent()
    )
  }

  override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

  private fun dedupKey(rec: SurveyedPinRecord): String {
    val latE7 = (rec.latitude * 1e7).roundToLong()
    val lonE7 = (rec.longitude * 1e7).roundToLong()
    return "${rec.label}:$latE7:$lonE7"
  }

  private fun toContentValues(rec: SurveyedPinRecord): ContentValues = ContentValues().apply {
    put("timestamp_ms", rec.timestampMs)
    put("label", rec.label)
    put("note", rec.note)
    put("latitude", rec.latitude)
    put("longitude", rec.longitude)
    put("height_m", rec.heightM)
    put("h_sigma_m", rec.hSigmaM)
    put("max_tilt_deg", rec.maxTiltDeg)
    put("samples", rec.samples)
    put("fix_label", rec.fixLabel)
    put("rtcm_source", rec.rtcmSource)
    put("hdg_deg", rec.hdgDeg)
    put("hdg_src", rec.hdgSrc)
    put("origin", rec.origin)
    put("dedup_key", dedupKey(rec))
  }

  fun insertPin(rec: SurveyedPinRecord): Long {
    val db = writableDatabase
    db.beginTransaction()
    return try {
      val rowId = db.insertWithOnConflict(TABLE, null, toContentValues(rec), SQLiteDatabase.CONFLICT_REPLACE)
      db.setTransactionSuccessful()
      rowId
    } finally {
      db.endTransaction()
    }
  }

  fun mergeImportedPins(pins: List<SurveyedPinRecord>): Int {
    if (pins.isEmpty()) return 0
    val db = writableDatabase
    var inserted = 0
    db.beginTransaction()
    try {
      for (rec in pins) {
        val id = db.insertWithOnConflict(TABLE, null, toContentValues(rec), SQLiteDatabase.CONFLICT_IGNORE)
        if (id != -1L) inserted++
      }
      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
    return inserted
  }

  fun loadAllDesc(): List<SurveyedPinRecord> {
    val db = readableDatabase
    val list = mutableListOf<SurveyedPinRecord>()
    db.rawQuery(
      "SELECT id,timestamp_ms,label,note,latitude,longitude,height_m,h_sigma_m,max_tilt_deg,samples,fix_label,rtcm_source,hdg_deg,hdg_src,origin FROM $TABLE ORDER BY id DESC",
      null
    ).use { c ->
      while (c.moveToNext()) {
        list += SurveyedPinRecord(
          id = c.getLong(0),
          timestampMs = c.getLong(1),
          label = c.getString(2),
          note = c.getString(3),
          latitude = c.getDouble(4),
          longitude = c.getDouble(5),
          heightM = c.getDouble(6),
          hSigmaM = c.getFloat(7),
          maxTiltDeg = c.getFloat(8),
          samples = c.getInt(9),
          fixLabel = c.getString(10),
          rtcmSource = c.getString(11),
          hdgDeg = c.getFloat(12),
          hdgSrc = c.getString(13),
          origin = c.getString(14)
        )
      }
    }
    return list
  }

  fun deletePin(id: Long) {
    val db = writableDatabase
    db.beginTransaction()
    try {
      db.delete(TABLE, "id=?", arrayOf(id.toString()))
      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
  }
}
