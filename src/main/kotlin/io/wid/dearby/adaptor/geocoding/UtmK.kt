package io.wid.dearby.adaptor.geocoding

import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

// UTM-K(EPSG:5179, GRS80 타원체 횡메르카토르) 좌표를 WGS84 위도 · 경도로 바꾼다. 도로명주소 좌표제공 API가 UTM-K(entX · entY)로 준다.
// GRS80과 WGS84의 차이는 1mm 안쪽이라 같은 것으로 본다. 식은 Snyder, "Map Projections: A Working Manual"(USGS 1395) 8장의 역변환이다
@Suppress("MagicNumber") // 식의 계수(Snyder 8-18 ~ 8-25)라 이름을 붙이지 않는다
internal object UtmK {
    private const val A = 6_378_137.0
    private const val F = 1 / 298.257222101
    private const val K0 = 0.9996
    private const val FALSE_EASTING = 1_000_000.0
    private const val FALSE_NORTHING = 2_000_000.0
    private val LAT0 = Math.toRadians(38.0)
    private val LON0 = Math.toRadians(127.5)

    private const val E2 = F * (2 - F)
    private const val EP2 = E2 / (1 - E2)
    private val M0 = meridianArc(LAT0)

    // (위도, 경도)
    fun toWgs84(x: Double, y: Double): Pair<Double, Double> {
        val m = M0 + (y - FALSE_NORTHING) / K0
        val mu = m / (A * (1 - E2 / 4 - 3 * E2.pow(2) / 64 - 5 * E2.pow(3) / 256))
        val e1 = (1 - sqrt(1 - E2)) / (1 + sqrt(1 - E2))
        val phi1 = mu + (3 * e1 / 2 - 27 * e1.pow(3) / 32) * sin(2 * mu) +
            (21 * e1.pow(2) / 16 - 55 * e1.pow(4) / 32) * sin(4 * mu) +
            (151 * e1.pow(3) / 96) * sin(6 * mu) +
            (1097 * e1.pow(4) / 512) * sin(8 * mu)
        val c1 = EP2 * cos(phi1).pow(2)
        val t1 = tan(phi1).pow(2)
        val n1 = A / sqrt(1 - E2 * sin(phi1).pow(2))
        val r1 = A * (1 - E2) / (1 - E2 * sin(phi1).pow(2)).pow(1.5)
        val d = (x - FALSE_EASTING) / (n1 * K0)
        val lat = phi1 - (n1 * tan(phi1) / r1) * (
            d.pow(2) / 2 -
                (5 + 3 * t1 + 10 * c1 - 4 * c1.pow(2) - 9 * EP2) * d.pow(4) / 24 +
                (61 + 90 * t1 + 298 * c1 + 45 * t1.pow(2) - 252 * EP2 - 3 * c1.pow(2)) * d.pow(6) / 720
            )
        val lon = LON0 + (
            d - (1 + 2 * t1 + c1) * d.pow(3) / 6 +
                (5 - 2 * c1 + 28 * t1 - 3 * c1.pow(2) + 8 * EP2 + 24 * t1.pow(2)) * d.pow(5) / 120
            ) / cos(phi1)
        return Math.toDegrees(lat) to Math.toDegrees(lon)
    }

    private fun meridianArc(phi: Double) = A * (
        (1 - E2 / 4 - 3 * E2.pow(2) / 64 - 5 * E2.pow(3) / 256) * phi -
            (3 * E2 / 8 + 3 * E2.pow(2) / 32 + 45 * E2.pow(3) / 1024) * sin(2 * phi) +
            (15 * E2.pow(2) / 256 + 45 * E2.pow(3) / 1024) * sin(4 * phi) -
            (35 * E2.pow(3) / 3072) * sin(6 * phi)
        )
}
