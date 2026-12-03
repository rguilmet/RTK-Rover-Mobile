package com.rtkrover.mobile.map

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.tan

enum class BaseMapLayer(val label: String, val maxNativeZoom: Int) {
  SATELLITE("SAT", 18),
  TOPO_OSM("OSM", 19),
  OFFLINE_MBTILES("MBTILE", 19),
  DARK_CAD("CAD", 23);

  fun nextLayer(): BaseMapLayer = when (this) {
    DARK_CAD -> SATELLITE
    SATELLITE -> TOPO_OSM
    TOPO_OSM -> OFFLINE_MBTILES
    OFFLINE_MBTILES -> DARK_CAD
  }
}

/**
 * Pure 64-bit Double Web Mercator (`EPSG:3857`) projection supporting zoom 1..23.
 */
object WebMercator {
  const val TILE_SIZE_PX: Double = 256.0
  private const val MAX_LAT: Double = 85.05112878

  fun latLonToWorldPx(lat: Double, lon: Double, zoom: Double): Pair<Double, Double> {
    val clampedLat = lat.coerceIn(-MAX_LAT, MAX_LAT)
    val scale = TILE_SIZE_PX * 2.0.pow(zoom)
    val x = ((lon + 180.0) / 360.0) * scale
    val latRad = clampedLat * PI / 180.0
    val y = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) * 0.5 * scale
    return x to y
  }

  fun worldPxToLatLon(wx: Double, wy: Double, zoom: Double): Pair<Double, Double> {
    val scale = TILE_SIZE_PX * 2.0.pow(zoom)
    val lon = (wx / scale) * 360.0 - 180.0
    val n = PI - (2.0 * PI * wy) / scale
    val lat = (180.0 / PI) * atan(sinh(n))
    return lat to lon
  }

  fun metersPerPixel(lat: Double, zoom: Double): Double {
    val latRad = lat.coerceIn(-MAX_LAT, MAX_LAT) * PI / 180.0
    return 156543.03392 * cos(latRad) / 2.0.pow(zoom)
  }

  fun latLonToTileXY(lat: Double, lon: Double, zoomInt: Int): Pair<Int, Int> {
    val (wx, wy) = latLonToWorldPx(lat, lon, zoomInt.toDouble())
    val maxIdx = (1 shl zoomInt) - 1
    val tx = floor(wx / TILE_SIZE_PX).toInt().coerceIn(0, maxIdx)
    val ty = floor(wy / TILE_SIZE_PX).toInt().coerceIn(0, maxIdx)
    return tx to ty
  }
}

/**
 * Asynchronous disk-cached XYZ + offline SQLite `.mbtiles` tile provider.
 */
class MapTileManager(context: Context) {
  private val appContext = context.applicationContext
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val cacheRoot = File(appContext.cacheDir, "tiles").apply { mkdirs() }
  private val memoryCache = object : LruCache<String, Bitmap>(96) {}
  private val inflight = Collections.synchronizedSet(HashSet<String>())

  private val _tileVersion = MutableStateFlow(0L)
  val tileVersion: StateFlow<Long> = _tileVersion.asStateFlow()

  @Volatile private var mbTilesDb: SQLiteDatabase? = null
  @Volatile var mbTilesMaxZoom: Int = 18
    private set

  fun openMbTiles(file: File): Result<Int> = runCatching {
    mbTilesDb?.close()
    val db = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
    var maxZ = 18
    runCatching {
      db.rawQuery("SELECT MAX(zoom_level) FROM tiles", null).use { c ->
        if (c.moveToFirst() && !c.isNull(0)) {
          maxZ = c.getInt(0).coerceIn(1, 21)
        }
      }
    }
    mbTilesDb = db
    mbTilesMaxZoom = maxZ
    memoryCache.evictAll()
    _tileVersion.value++
    maxZ
  }

  fun getTileOrLoad(layer: BaseMapLayer, z: Int, x: Int, y: Int): Bitmap? {
    if (layer == BaseMapLayer.DARK_CAD) return null
    val key = "${layer.name}:$z:$x:$y"
    memoryCache.get(key)?.let { return it }

    if (inflight.add(key)) {
      scope.launch {
        try {
          val bmp = when (layer) {
            BaseMapLayer.OFFLINE_MBTILES -> readFromMbTiles(z, x, y)
            BaseMapLayer.SATELLITE -> readOrFetchUrl(
              subdir = "sat",
              z = z, x = x, y = y,
              urlStr = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/$z/$y/$x"
            )
            BaseMapLayer.TOPO_OSM -> readOrFetchUrl(
              subdir = "osm",
              z = z, x = x, y = y,
              urlStr = "https://tile.openstreetmap.org/$z/$x/$y.png"
            )
            BaseMapLayer.DARK_CAD -> null
          }
          if (bmp != null) {
            memoryCache.put(key, bmp)
            _tileVersion.value++
          }
        } finally {
          inflight.remove(key)
        }
      }
    }
    return null
  }

  private fun readFromMbTiles(z: Int, x: Int, y: Int): Bitmap? {
    val db = mbTilesDb ?: return null
    // MBTiles specification stores rows in TMS order (origin bottom-left)
    val tmsY = (1 shl z) - 1 - y
    return runCatching {
      db.rawQuery(
        "SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=? LIMIT 1",
        arrayOf(z.toString(), x.toString(), tmsY.toString())
      ).use { cursor ->
        if (!cursor.moveToFirst()) return@use null
        val blob = cursor.getBlob(0) ?: return@use null
        BitmapFactory.decodeByteArray(blob, 0, blob.size)
      }
    }.getOrNull()
  }

  private fun readOrFetchUrl(subdir: String, z: Int, x: Int, y: Int, urlStr: String): Bitmap? {
    val tileFile = File(cacheRoot, "$subdir/$z/$x/$y.tile")
    if (tileFile.exists() && tileFile.length() > 0L) {
      BitmapFactory.decodeFile(tileFile.absolutePath)?.let { return it }
    }
    val bytes = runCatching {
      val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
        connectTimeout = 4500
        readTimeout = 4500
        setRequestProperty("User-Agent", "RTK-Rover-Mobile/0.2")
      }
      try {
        if (conn.responseCode in 200..299) {
          conn.inputStream.use { it.readBytes() }
        } else null
      } finally {
        conn.disconnect()
      }
    }.getOrNull() ?: return null

    runCatching {
      tileFile.parentFile?.mkdirs()
      tileFile.writeBytes(bytes)
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
  }

  fun close() {
    mbTilesDb?.close()
    mbTilesDb = null
  }
}
