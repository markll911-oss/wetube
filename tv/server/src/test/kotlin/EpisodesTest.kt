import com.wetube.app.data.Episodes
import com.wetube.app.data.VideoItem
import com.wetube.tv.Library
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EpisodesTest {
    @Test fun numbersAndSeasons() {
        for (t in listOf("مسلسل ليالي الحلقة 7 مترجمة", "مسلسل ليالي الحلقة ٧", "ليالي الجزء 2 الحلقة 7", "Layali S02E07", "Layali Season 2 Episode 7", "ليالي | الموسم الثاني | الحلقة 7", "ليالي ح7")) assertEquals(7, Episodes.number(t), t)
        assertEquals(3, Episodes.number("الفيلم الجزء 3")); assertNull(Episodes.number("Step 3 of cooking"))
        assertEquals(2, Episodes.season("ليالي الموسم الثاني الحلقة 7")); assertEquals(2, Episodes.season("Layali S02E07")); assertEquals(1, Episodes.season("ليالي الحلقة 7"))
        assertTrue(Episodes.sameShow("مسلسل ليالي الشمال الجزء 2 الحلقة 7", "ليالي الشمال الموسم الثاني الحلقة 8"))
        assertFalse(Episodes.sameShow("ليالي الشمال الموسم الثاني الحلقة 7", "ليالي الشمال الحلقة 8"))
        assertFalse(Episodes.sameShow("مسلسل غير الحلقة 7", "مسلسل ذلك الزيدي الحلقة 8"))
        assertEquals("ليالي الشمال", Episodes.seriesName("ليالي الشمال الحلقة ٧ مترجمة"))
    }

    @Test fun goesOnWithTheSeries() {
        val file = File.createTempFile("lib", ".json").apply { delete() }; val l = Library(file)
        fun ep(n: Int) = VideoItem("https://youtu.be/ep$n", "مسلسل ليالي الحلقة $n", durationSec = 2700).toJson()
        fun change(op: String, vararg p: Pair<String, Any>) = l.change(JSONObject(p.toMap()).put("op", op))
        fun going(x: Library = l) = x.toJson().getJSONArray("going").map { (it as JSONObject).let { o -> o.optInt("ep") to o.optBoolean("after") } }
        change("watched", "item" to ep(6)); change("progress", "url" to "https://youtu.be/ep6", "pos" to 900_000, "dur" to 2_700_000)
        change("watched", "item" to ep(7)); change("progress", "url" to "https://youtu.be/ep7", "pos" to 750_000, "dur" to 2_700_000)
        assertEquals(listOf(7 to false), going(), "the series once, with the episode left part-way")
        change("follows", "url" to "https://youtu.be/ep7", "item" to ep(8)); change("progress", "url" to "https://youtu.be/ep7", "pos" to 2_690_000, "dur" to 2_700_000)
        assertEquals(listOf(8 to true), going(), "the next one after the end"); assertEquals(listOf(8 to true), going(Library(file)), "kept")
        change("watched", "item" to VideoItem("https://youtu.be/film", "فيلم", durationSec = 5000).toJson()); assertEquals(1, going().size)
        change("progress", "url" to "https://youtu.be/film", "pos" to 900_000, "dur" to 5_000_000); assertEquals(2, going().size)
        change("leave", "item" to ep(8)); assertEquals(listOf(0 to false), going())
        file.delete()
    }

    @Test fun songsAreNotKept() {
        val f = java.io.File.createTempFile("songs", ".json"); f.delete(); val l = com.wetube.tv.Library(f)
        fun watch(l: com.wetube.tv.Library, url: String, title: String, pos: Long, dur: Long, music: Boolean = false) {
            val v = VideoItem("https://youtu.be/$url", title)
            l.change(JSONObject().put("op", "watched").put("item", v.toJson()))
            l.change(JSONObject().put("op", "progress").put("url", v.url).put("title", title).put("music", music).put("pos", pos).put("dur", dur))
        }
        fun kept(l: com.wetube.tv.Library) = l.toJson().getJSONArray("progress").map { (it as org.json.JSONArray).getString(0).substringAfterLast('/') }.toSet()
        watch(l, "song", "Aggan La K Sanun (Official Audio) | Wiki Rana", 33_000, 129_000); watch(l, "long", "Punjabi Mujra Songs Jukebox", 900_000, 3_600_000)
        watch(l, "live", "Atif Aslam at the arena", 900_000, 3_600_000, music = true)
        assertEquals(emptySet(), kept(l)); assertEquals(0, l.toJson().getJSONArray("going").length())
        watch(l, "ep", "Mohabbat Episode 06 [Eng Sub]", 900_000, 2_333_000); watch(l, "shortep", "مسلسل قصير الحلقة 3", 60_000, 300_000); watch(l, "film", "Full Movie with songs", 900_000, 7_200_000)
        assertEquals(setOf("ep", "shortep", "film"), kept(l)); assertEquals(3, l.toJson().getJSONArray("going").length())
        // Songs kept by an older version go at the next start; the rest stays.
        val o = JSONObject(f.readText()); o.getJSONArray("progress").put(org.json.JSONArray("[\"https://youtu.be/song\",33000,0.2558]")); f.writeText(o.toString())
        assertEquals(setOf("ep", "shortep", "film"), kept(com.wetube.tv.Library(f)))
    }

    @Test fun oneSeriesFromItsOwnChannel() {
        fun v(title: String, by: String, sec: Long = 2400) = VideoItem("https://youtu.be/" + (title + by).hashCode(), title, by, sec)
        fun geo(n: Int, by: String = "HAR PAL GEO") = v("Mohabbat Episode %02d [Eng Sub] Feroze Khan - Nawal Saeed | December 2026 - HAR PAL GEO".format(n), by)
        // As on the TV, 2026-12-28.
        val pool = (1..25).filter { it != 9 }.map { geo(it, if (it == 23) "HAR PAL GEO and Mohabbat_Official" else "HAR PAL GEO") } + geo(9, "Some Copy") + geo(5, "MS Review") +
            geo(26, "Dera Production 2.0") + geo(27, "MS Review") + v("Mohabbat Tujhe Alvida | Episode 28 | Eng Sub | Digitally Powered By Master Paints", "HUM TV") +
            v("Meem Se Mohabbat Episode 29", "HUM TV") + v("Meem Se Mohabbat Episode 30", "HUM TV")
        val got = Episodes.choose(geo(6), pool.shuffled(java.util.Random(1)))
        assertEquals((1..25).toList(), got.keys.toList()); assertEquals("HAR PAL GEO", got[5]!!.uploader); assertEquals("Some Copy", got[9]!!.uploader)
        // The channel's own 26 takes the copy's place once it is out, and 27 still waits.
        assertEquals("HAR PAL GEO", Episodes.choose(geo(6), pool + geo(26)).let { assertEquals(26, it.keys.last()); it[26]!!.uploader })
        // Without a channel that has most of them, every copy counts.
        assertEquals((1..6).toList(), Episodes.choose(geo(1, "a"), (2..6).map { geo(it, "channel $it") }).keys.toList())
        assertEquals(listOf("Mohabbat", "Mohabbat Tujhe Alvida", "Meem Se Mohabbat"), Episodes.groups(pool).map { it.name }.sortedBy { it.length }.let { listOf(it[0], it[2], it[1]) })
        assertTrue(Episodes.sameShow("مسلسل غرامية الحلقة 1 مدبلج", "غرامية | الحلقة 2 | مدبلج بالعربي")); assertFalse(Episodes.sameShow("مسلسل حب الحلقة 1", "مسلسل حب اعمى الحلقة 2"))
        // A folder that version 23 filled wrongly is put right at the start.
        val f = File.createTempFile("shows", ".json"); fun j(x: VideoItem) = x.toJson()
        f.writeText(JSONArray().put(JSONObject().put("id", "a").put("name", "Mohabbat").put("seed", j(geo(6))).put("asked", 5L).put("grown", 5L).put("complete", true).put("fresh", JSONArray())
            .put("eps", JSONArray(pool.filter { it.uploader != "MS Review" || "27" in it.title }.map { JSONArray().put(Episodes.number(it.title)).put(j(it)) }))).toString())
        val s = com.wetube.tv.Shows(f, {}, { _, _ -> emptyList() }, { _, _, _ -> null }); val o = s.list().getJSONObject(0)
        assertEquals(25, o.getInt("last")); assertEquals(25, o.getInt("count")); assertEquals(1, s.due().size); f.delete()
    }
}
