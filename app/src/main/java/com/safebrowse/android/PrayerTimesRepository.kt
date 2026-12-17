package com.safebrowse.android

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.LocalTime
import java.util.Locale

internal data class PrayerTimes(val fajr: LocalTime, val isha: LocalTime)

internal object PrayerTimesRepository {
    private const val BASE_URL = "https://api.aladhan.com/v1/timingsByCity"

    fun fetch(city: String, country: String, date: LocalDate): PrayerTimes {
        require(city.isNotBlank()) { "Enter a city." }
        require(country.isNotBlank()) { "Enter a country." }

        val formattedDate = date.format(DateTimeFormatter.ofPattern("dd-MM-yyyy", Locale.US))
        val cityParam = URLEncoder.encode(city.trim(), "UTF-8")
        val countryParam = URLEncoder.encode(country.trim(), "UTF-8")
        val methodParam = if (
            country.trim().equals("Pakistan", ignoreCase = true) ||
            country.trim().equals("PK", ignoreCase = true)
        ) "&method=1" else ""

        val connection = (URL(
            "$BASE_URL/$formattedDate?city=$cityParam&country=$countryParam$methodParam"
        ).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12_000
            readTimeout = 12_000
            setRequestProperty("Accept", "application/json")
        }

        try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            if (status !in 200..299) {
                throw IllegalStateException("Prayer-time service returned HTTP $status.")
            }

            val root = JSONObject(body)
            if (root.optInt("code") != 200) {
                throw IllegalStateException(root.optString("status", "Could not retrieve prayer times."))
            }
            val timings = root.getJSONObject("data").getJSONObject("timings")
            return PrayerTimes(
                parseTime(timings.getString("Fajr")),
                parseTime(timings.getString("Isha"))
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun parseTime(raw: String): LocalTime {
        val clean = raw.trim().substringBefore(" ").take(5)
        return LocalTime.parse(clean)
    }
}
