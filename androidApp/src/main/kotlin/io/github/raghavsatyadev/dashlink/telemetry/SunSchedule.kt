package io.github.raghavsatyadev.dashlink.telemetry

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lightweight NOAA-style astronomical sunrise/sunset calculation from GPS coordinates and UTC
 * time. Uses solar elevation angle directly so polar regions, the date line, and longitudes whose
 * sunset crosses UTC midnight need no special-case wrapping.
 */
object SunSchedule {
  /** Standard sunrise/sunset solar elevation including atmospheric refraction and solar radius. */
  private const val HORIZON_DEG = -0.833

  /** True when the sun is below the standard horizon at ([latDeg], [lonDeg]) at [epochMs]. */
  fun isDark(latDeg: Double, lonDeg: Double, epochMs: Long): Boolean {
    if (latDeg.isNaN() || lonDeg.isNaN()) return false
    return solarElevationDeg(latDeg, lonDeg, epochMs) < HORIZON_DEG
  }

  /** Solar elevation angle in degrees (-90..+90) using NOAA fractional-year approximations. */
  fun solarElevationDeg(latDeg: Double, lonDeg: Double, epochMs: Long): Double {
    val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = epochMs }
    val dayOfYear = cal.get(Calendar.DAY_OF_YEAR)
    val daysInYear = cal.getActualMaximum(Calendar.DAY_OF_YEAR).toDouble()
    val hour = cal.get(Calendar.HOUR_OF_DAY)
    val minute = cal.get(Calendar.MINUTE)
    val second = cal.get(Calendar.SECOND)
    val utcMinutes = hour * 60.0 + minute + second / 60.0

    // Fractional year (radians), NOAA Solar Calculation formula.
    val gamma = (2.0 * PI / daysInYear) * (dayOfYear - 1 + (hour - 12.0) / 24.0)

    // Equation of time (minutes).
    val eqTime =
      229.18 *
        (0.000075 +
          0.001868 * cos(gamma) -
          0.032077 * sin(gamma) -
          0.014615 * cos(2.0 * gamma) -
          0.040849 * sin(2.0 * gamma))

    // Solar declination angle (radians).
    val decl =
      0.006918 -
        0.399912 * cos(gamma) +
        0.070257 * sin(gamma) -
        0.006758 * cos(2.0 * gamma) +
        0.000907 * sin(2.0 * gamma) -
        0.002697 * cos(3.0 * gamma) +
        0.00148 * sin(3.0 * gamma)

    // True solar time normalized into [0, 1440) minutes.
    var tst = (utcMinutes + eqTime + 4.0 * lonDeg) % 1440.0
    if (tst < 0.0) tst += 1440.0

    val hourAngleRad = Math.toRadians(tst / 4.0 - 180.0)
    val latRad = Math.toRadians(latDeg.coerceIn(-90.0, 90.0))
    val sinElev = (sin(latRad) * sin(decl) + cos(latRad) * cos(decl) * cos(hourAngleRad)).coerceIn(-1.0, 1.0)
    return Math.toDegrees(asin(sinElev))
  }
}
