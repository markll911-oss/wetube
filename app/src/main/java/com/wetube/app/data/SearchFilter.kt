package com.wetube.app.data

/** Search results order, like YouTube's "Sort by" filter, plus "Oldest first" which YouTube itself lacks. */
enum class SearchSort(val ar: String, val en: String) {
    RELEVANCE("الأنسب", "Relevance"),
    NEWEST("الأحدث أولاً", "Newest first"),
    OLDEST("الأقدم أولاً", "Oldest first"),
    VIEWS("الأكثر مشاهدة", "Most viewed"),
}

/** "Upload date" filter. [days] is how far back a video may be (0 = any time). */
enum class SearchDate(val ar: String, val en: String, val days: Int, val yt: Int) {
    ANY("أي وقت", "Any time", 0, FilteredSearch.DATE_ANY),
    TODAY("اليوم", "Today", 1, FilteredSearch.DATE_TODAY),
    WEEK("هذا الأسبوع", "This week", 7, FilteredSearch.DATE_WEEK),
    MONTH("آخر شهر", "Last month", 31, FilteredSearch.DATE_MONTH),
    // YouTube has no "3 months": it is asked for this year, and older ones are dropped here.
    MONTHS3("آخر 3 شهور", "Last 3 months", 92, FilteredSearch.DATE_YEAR),
    YEAR("آخر سنة", "Last year", 366, FilteredSearch.DATE_YEAR),
}

/** "Length" filter: short = under 4 minutes, medium = 4 to 20, long = over 20 (full episodes). */
enum class SearchLength(val ar: String, val en: String, val yt: Int) {
    ANY("أي طول", "Any length", FilteredSearch.LENGTH_ANY),
    SHORT("أقل من 4 دقائق", "Under 4 minutes", FilteredSearch.LENGTH_SHORT),
    MEDIUM("4 إلى 20 دقيقة", "4–20 minutes", FilteredSearch.LENGTH_MEDIUM),
    LONG("أكثر من 20 دقيقة", "Over 20 minutes", FilteredSearch.LENGTH_LONG),
}

data class SearchFilter(
    val sort: SearchSort = SearchSort.RELEVANCE,
    val date: SearchDate = SearchDate.ANY,
    val length: SearchLength = SearchLength.ANY,
) {
    val isDefault get() = this == SearchFilter()
    val key get() = "${sort.name}/${date.name}/${length.name}"

    /** YouTube's own filter parameter (oldest first asks YouTube by relevance and is sorted here). */
    fun youTubeParams(): String = FilteredSearch.params(
        when (sort) { SearchSort.NEWEST -> FilteredSearch.SORT_DATE; SearchSort.VIEWS -> FilteredSearch.SORT_VIEWS; else -> FilteredSearch.SORT_RELEVANCE },
        date.yt, length.yt,
    )

    /**
     * Applies the filter to results from every site (other sites can't filter by themselves, and YouTube's
     * "this year" is wider than "last 3 months"). With a date filter, videos with no known date are left out.
     * Sorting is stable, so videos with the same date keep the order the search found them in.
     */
    fun apply(items: List<VideoItem>, now: Long = System.currentTimeMillis()): List<VideoItem> {
        var r = items
        if (date != SearchDate.ANY) {
            val from = now - date.days * 24L * 3600 * 1000
            r = r.filter { it.uploadedAt in from..(now + 24L * 3600 * 1000) }
        }
        r = when (length) {
            SearchLength.ANY -> r
            SearchLength.SHORT -> r.filter { it.durationSec in 1 until 4 * 60 }
            SearchLength.MEDIUM -> r.filter { it.durationSec in 4 * 60..20 * 60 }
            SearchLength.LONG -> r.filter { it.durationSec < 0 || it.durationSec > 20 * 60 }
        }
        return when (sort) {
            SearchSort.RELEVANCE -> r
            // Unknown dates or views go last.
            SearchSort.NEWEST -> r.sortedByDescending { it.uploadedAt }
            SearchSort.OLDEST -> r.sortedBy { if (it.uploadedAt > 0) it.uploadedAt else Long.MAX_VALUE }
            SearchSort.VIEWS -> r.sortedByDescending { it.viewCount }
        }
    }
}
