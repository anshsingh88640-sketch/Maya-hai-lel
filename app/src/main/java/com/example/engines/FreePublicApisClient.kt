package com.example.engines

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Curated Free, Zero-Auth (`Auth: No`) Public APIs Client sourced from `public-apis/public-apis`.
 *
 * Includes 10 reliable, HTTPS-only, JSON REST APIs that work instantly without any API key or AI quota:
 * 1. Open-Meteo (Live weather & forecast for any city, defaults to Patna)
 * 2. Frankfurter (ECB live currency conversion, e.g., USD -> INR)
 * 3. Free Dictionary API (English word definitions & usage)
 * 4. Wikipedia REST API (Crisp topic summaries)
 * 5. REST Countries (Capital, population, region, currency)
 * 6. CoinGecko (Live crypto prices in INR & USD)
 * 7. JokeAPI (Safe-mode jokes)
 * 8. Hacker News API (Live top tech headlines)
 * 9. Advice Slip API (Quick daily advice)
 * 10. Useless Facts API (Fun random trivia facts for Shorts/chat)
 */
class FreePublicApisClient(
    private val client: OkHttpClient = defaultClient(),
    private val baseUrls: BaseUrls = BaseUrls()
) {
    data class BaseUrls(
        val openMeteoGeo: String = "https://geocoding-api.open-meteo.com/v1",
        val openMeteoForecast: String = "https://api.open-meteo.com/v1",
        val frankfurter: String = "https://api.frankfurter.app",
        val dictionary: String = "https://api.dictionaryapi.dev/api/v2/entries/en",
        val wikipedia: String = "https://en.wikipedia.org/api/rest_v1/page/summary",
        val restCountries: String = "https://restcountries.com/v3.1/name",
        val coinGecko: String = "https://api.coingecko.com/api/v3",
        val jokeApi: String = "https://v2.jokeapi.dev/joke",
        val hackerNews: String = "https://hacker-news.firebaseio.com/v0",
        val adviceSlip: String = "https://api.adviceslip.com",
        val uselessFacts: String = "https://uselessfacts.jsph.pl/api/v2/facts"
    )

    companion object {
        private val SAFE_CURRENCY = Regex("^[A-Z]{3}$")
        private val SAFE_CRYPTO_ID = Regex("^[a-z0-9\\-]{2,40}$")

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()

        private fun encodeSegment(raw: String): String =
            URLEncoder.encode(raw.trim(), StandardCharsets.UTF_8.name()).replace("+", "%20")

        fun resolveCryptoId(raw: String): String {
            val lower = raw.trim().lowercase(Locale.ROOT)
            return when {
                lower.contains("btc") || lower.contains("bitcoin") -> "bitcoin"
                lower.contains("eth") || lower.contains("ethereum") -> "ethereum"
                lower.contains("sol") || lower.contains("solana") -> "solana"
                lower.contains("doge") || lower.contains("dogecoin") -> "dogecoin"
                lower.contains("xrp") || lower.contains("ripple") -> "ripple"
                lower.contains("bnb") -> "binancecoin"
                lower.contains("usdt") || lower.contains("tether") -> "tether"
                else -> lower.replace(Regex("[^a-z0-9\\-]"), "").ifBlank { "bitcoin" }
            }
        }

        private fun weatherCodeToHinglish(code: Int): String = when (code) {
            0 -> "saaf aasmaan (Clear)"
            1, 2 -> "halke baadal (Partly cloudy)"
            3 -> "baadal chhaye (Overcast)"
            45, 48 -> "kohra / fog"
            51, 53, 55, 61, 63, 65 -> "baarish (Rain)"
            71, 73, 75 -> "barf / snow"
            80, 81, 82 -> "tez baarish ke showers"
            95, 96, 99 -> "aandhi aur bijli (Thunderstorm)"
            else -> "normal mausam"
        }
    }

    // 1. Open-Meteo — Real-time weather for any city (defaults to Patna)
    suspend fun getWeather(city: String = "Patna"): String = withContext(Dispatchers.IO) {
        val targetCity = city.trim().take(60).ifBlank { "Patna" }
        safeCall("Weather") {
            val geoBody = fetchGet("${baseUrls.openMeteoGeo}/search?name=${encodeSegment(targetCity)}&count=1&language=en&format=json")
                ?: return@safeCall "Abhi '$targetCity' ka weather server se nahi mil paaya."
            val geoFirst = JSONObject(geoBody).optJSONArray("results")?.optJSONObject(0)
                ?: return@safeCall "City '$targetCity' nahi mili — koi aur city name try karo."
            val lat = geoFirst.optDouble("latitude")
            val lon = geoFirst.optDouble("longitude")
            val resolvedName = geoFirst.optString("name", targetCity)
            val country = geoFirst.optString("country", "")

            val forecastBody = fetchGet(
                "${baseUrls.openMeteoForecast}/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m"
            ) ?: return@safeCall "$resolvedName ka live forecast fetch nahi hua."

            val current = JSONObject(forecastBody).optJSONObject("current")
                ?: return@safeCall "$resolvedName ka weather data empty aaya."
            val temp = current.optDouble("temperature_2m")
            val feels = current.optDouble("apparent_temperature")
            val humidity = current.optInt("relative_humidity_2m")
            val wind = current.optDouble("wind_speed_10m")
            val desc = weatherCodeToHinglish(current.optInt("weather_code", 0))
            val place = if (country.isNotBlank()) "$resolvedName, $country" else resolvedName
            "$place ka live mausam: ${temp}°C (feels ${feels}°C), $desc, humidity $humidity%, wind $wind km/h."
        }
    }

    // 2. Frankfurter — Live FX currency conversion (ECB rates)
    suspend fun convertCurrency(amount: Double = 1.0, from: String = "USD", to: String = "INR"): String = withContext(Dispatchers.IO) {
        val cleanFrom = from.trim().uppercase(Locale.ROOT)
        val cleanTo = to.trim().uppercase(Locale.ROOT)
        if (!SAFE_CURRENCY.matches(cleanFrom) || !SAFE_CURRENCY.matches(cleanTo)) {
            return@withContext "Valid 3-letter currency codes do (jaise USD to INR)."
        }
        val safeAmt = if (amount.isFinite() && amount > 0.0) amount else 1.0
        safeCall("Currency") {
            val body = fetchGet("${baseUrls.frankfurter}/latest?amount=$safeAmt&from=$cleanFrom&to=$cleanTo")
                ?: return@safeCall "$cleanFrom se $cleanTo rate abhi fetch nahi hua."
            val obj = JSONObject(body)
            val rates = obj.optJSONObject("rates") ?: return@safeCall "Currency rate response incomplete hai."
            val converted = rates.optDouble(cleanTo, Double.NaN)
            if (converted.isNaN()) return@safeCall "$cleanTo rate nahi mila."
            val date = obj.optString("date", "latest")
            val amtFmt = if (safeAmt % 1.0 == 0.0) safeAmt.toInt().toString() else String.format(Locale.US, "%.2f", safeAmt)
            "$amtFmt $cleanFrom = ${String.format(Locale.US, "%.2f", converted)} $cleanTo (ECB rate: $date)."
        }
    }

    // 3. Free Dictionary API — Instant English word meaning
    suspend fun defineWord(word: String): String = withContext(Dispatchers.IO) {
        val clean = word.trim().lowercase(Locale.ROOT).take(48)
        if (clean.isBlank() || !Regex("^[a-z\\-']+$").matches(clean)) {
            return@withContext "Koi ek valid English word bolo jiska meaning jaanna hai."
        }
        safeCall("Dictionary") {
            val body = fetchGet("${baseUrls.dictionary}/${encodeSegment(clean)}")
                ?: return@safeCall "'$clean' ka dictionary meaning nahi mila."
            val entry = JSONArray(body).optJSONObject(0)
                ?: return@safeCall "'$clean' dictionary mein nahi mila."
            val meaning = entry.optJSONArray("meanings")?.optJSONObject(0)
            val part = meaning?.optString("partOfSpeech").orEmpty()
            val defObj = meaning?.optJSONArray("definitions")?.optJSONObject(0)
            val def = defObj?.optString("definition").orEmpty()
            val example = defObj?.optString("example").orEmpty()
            if (def.isBlank()) return@safeCall "'$clean' ki definition empty mili."
            buildString {
                append(clean.replaceFirstChar { it.uppercaseChar() })
                if (part.isNotBlank()) append(" ($part)")
                append(": $def")
                if (example.isNotBlank()) append(" Example: \"$example\"")
            }
        }
    }

    // 4. Wikipedia REST API — Crisp factual summary
    suspend fun getWikiSummary(topic: String): String = withContext(Dispatchers.IO) {
        val clean = topic.trim().take(80)
        if (clean.isBlank()) return@withContext "Kis topic ke baare mein Wikipedia summary chahiye?"
        safeCall("Wikipedia") {
            val slug = encodeSegment(clean.replace(' ', '_'))
            val body = fetchGet("${baseUrls.wikipedia}/$slug")
                ?: return@safeCall "'$clean' ka Wikipedia page nahi mila."
            val obj = JSONObject(body)
            val title = obj.optString("title", clean)
            val extract = obj.optString("extract").trim()
            if (extract.isBlank()) return@safeCall "'$title' ka summary empty hai."
            "$title: ${extract.take(360)}"
        }
    }

    // 5. REST Countries — Capital, population, region, currency
    suspend fun getCountryInfo(countryName: String): String = withContext(Dispatchers.IO) {
        val clean = countryName.trim().take(60)
        if (clean.isBlank()) return@withContext "Kis country ki info chahiye?"
        safeCall("Countries") {
            val body = fetchGet("${baseUrls.restCountries}/${encodeSegment(clean)}?fields=name,capital,population,region,currencies")
                ?: return@safeCall "'$clean' country data nahi mila."
            val item = JSONArray(body).optJSONObject(0)
                ?: return@safeCall "'$clean' country nahi mili."
            val name = item.optJSONObject("name")?.optString("common").orEmpty().ifBlank { clean }
            val capital = item.optJSONArray("capital")?.optString(0).orEmpty().ifBlank { "N/A" }
            val region = item.optString("region", "N/A")
            val pop = item.optLong("population", 0L)
            val currCode = item.optJSONObject("currencies")?.keys()?.asSequence()?.firstOrNull().orEmpty()
            val currName = if (currCode.isNotBlank()) {
                item.optJSONObject("currencies")?.optJSONObject(currCode)?.optString("name").orEmpty()
            } else ""
            val popStr = if (pop > 0) String.format(Locale.US, "%,d", pop) else "N/A"
            val currText = if (currCode.isNotBlank()) "$currName ($currCode)" else "N/A"
            "$name: Capital $capital, Region $region, Population $popStr, Currency $currText."
        }
    }

    // 6. CoinGecko — Live crypto prices (INR + USD)
    suspend fun getCryptoPrice(coinQuery: String = "bitcoin"): String = withContext(Dispatchers.IO) {
        val id = resolveCryptoId(coinQuery)
        if (!SAFE_CRYPTO_ID.matches(id)) return@withContext "Valid crypto name bolo (jaise bitcoin, ethereum, solana)."
        safeCall("CoinGecko") {
            val body = fetchGet("${baseUrls.coinGecko}/simple/price?ids=$id&vs_currencies=inr,usd&include_24hr_change=true")
                ?: return@safeCall "$id ka live price abhi fetch nahi hua."
            val coin = JSONObject(body).optJSONObject(id)
                ?: return@safeCall "Crypto '$id' nahi mila — bitcoin, ethereum ya solana try karo."
            val inr = coin.optDouble("inr", 0.0)
            val usd = coin.optDouble("usd", 0.0)
            val chg = coin.optDouble("usd_24h_change", 0.0)
            val label = id.replaceFirstChar { it.uppercaseChar() }
            "$label live price: ₹${String.format(Locale.US, "%,.2f", inr)} ($${String.format(Locale.US, "%,.2f", usd)}), 24h: ${String.format(Locale.US, "%+.2f", chg)}%."
        }
    }

    // 7. JokeAPI — Safe-mode clean joke
    suspend fun getRandomJoke(): String = withContext(Dispatchers.IO) {
        safeCall("JokeAPI") {
            val body = fetchGet("${baseUrls.jokeApi}/Any?safe-mode")
                ?: return@safeCall "Abhi joke fetch nahi hua, thodi der baad try karo."
            val obj = JSONObject(body)
            if (obj.optString("type") == "twopart") {
                val setup = obj.optString("setup")
                val delivery = obj.optString("delivery")
                "$setup — $delivery"
            } else {
                obj.optString("joke").ifBlank { "Ek Mast joke ready nahi mila abhi." }
            }
        }
    }

    // 8. Hacker News API — Top tech headlines (great for creators & coders)
    suspend fun getTopTechNews(limit: Int = 5): String = withContext(Dispatchers.IO) {
        val count = limit.coerceIn(1, 5)
        safeCall("Hacker News") {
            val idsBody = fetchGet("${baseUrls.hackerNews}/topstories.json")
                ?: return@safeCall "Tech headlines abhi load nahi hui."
            val ids = JSONArray(idsBody)
            val lines = mutableListOf<String>()
            for (i in 0 until minOf(count, ids.length())) {
                val id = ids.optLong(i, -1L)
                if (id <= 0) continue
                val itemRaw = fetchGet("${baseUrls.hackerNews}/item/$id.json") ?: continue
                val title = JSONObject(itemRaw).optString("title").trim()
                if (title.isNotBlank()) lines += "${lines.size + 1}. $title"
            }
            if (lines.isEmpty()) "Abhi koi tech story fetch nahi hui."
            else "Top Tech News (Hacker News):\n${lines.joinToString("\n")}"
        }
    }

    // 9. Advice Slip API — Quick practical advice
    suspend fun getRandomAdvice(): String = withContext(Dispatchers.IO) {
        safeCall("AdviceSlip") {
            val body = fetchGet("${baseUrls.adviceSlip}/advice")
                ?: return@safeCall "Abhi advice fetch nahi hui."
            val slip = JSONObject(body).optJSONObject("slip")
            slip?.optString("advice")?.takeIf { it.isNotBlank() }
                ?: "Chhote daily steps hi bada result laate hain!"
        }
    }

    // 10. Useless Facts API — Fun trivia fact for YouTube Shorts hooks
    suspend fun getFunFact(): String = withContext(Dispatchers.IO) {
        safeCall("UselessFacts") {
            val body = fetchGet("${baseUrls.uselessFacts}/random?language=en")
                ?: return@safeCall "Abhi fun fact fetch nahi hua."
            JSONObject(body).optString("text").trim().ifBlank { "Abhi koi naya fact nahi mila." }
        }
    }

    private suspend fun safeCall(apiName: String, block: suspend () -> String): String = try {
        block()
    } catch (_: SocketTimeoutException) {
        "$apiName timeout ho gaya — internet speed check karo."
    } catch (_: IOException) {
        "Offline lag raha hai — $apiName abhi unreachable hai."
    } catch (err: Exception) {
        "$apiName error: ${err.message ?: "unknown"}"
    }

    private fun fetchGet(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "application/json")
            .header("User-Agent", "MayaAI-Android")
            .build()
        return client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return null
            res.body?.string()?.takeIf { it.isNotBlank() }
        }
    }
}
