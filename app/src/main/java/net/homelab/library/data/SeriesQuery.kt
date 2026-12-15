package net.homelab.library.data

import org.json.JSONArray
import org.json.JSONObject

/** How to list books. Always limited to EPUB/PDF. */
data class SeriesQuery(
    val text: String = "",
    val libraryIds: List<Int> = emptyList(),
    /** Libraries to leave out (switched off in Settings). */
    val excludeLibraryIds: List<Int> = emptyList(),
    val genreId: Int? = null,
    val writerId: Int? = null,
    val writerIds: List<Int> = emptyList(),
    val collectionId: Int? = null,
    val onlyStarted: Boolean = false,
    val sort: Sort = Sort.Title,
) {
    enum class Sort(val field: Int, val ascending: Boolean) {
        Title(1, true),
        Newest(2, false),
        LastRead(7, false),
        MyRating(10, false),
    }

    /** Builds Kavita's SeriesFilterV2Dto. Field/comparison numbers are from Kavita's API. */
    fun toFilterJson(): JSONObject {
        val st = JSONArray()
        st.put(stmt(FIELD_FORMATS, CONTAINS, "${KFormat.EPUB},${KFormat.PDF}"))
        if (text.isNotBlank()) st.put(stmt(FIELD_NAME, MATCHES, text.trim()))
        if (libraryIds.isNotEmpty()) st.put(stmt(FIELD_LIBRARIES, EQUAL, libraryIds.joinToString(",")))
        if (excludeLibraryIds.isNotEmpty()) st.put(stmt(FIELD_LIBRARIES, NOT_CONTAINS, excludeLibraryIds.joinToString(",")))
        genreId?.let { st.put(stmt(FIELD_GENRES, CONTAINS, it.toString())) }
        val writers = (listOfNotNull(writerId) + writerIds).distinct()
        if (writers.isNotEmpty()) st.put(stmt(FIELD_WRITERS, CONTAINS, writers.joinToString(",")))
        collectionId?.let { st.put(stmt(FIELD_COLLECTIONS, CONTAINS, it.toString())) }
        if (onlyStarted) st.put(stmt(FIELD_READ_PROGRESS, GREATER_THAN, "0"))
        return JSONObject()
            .put("id", 0)
            .put("name", "")
            .put("statements", st)
            .put("combination", 1) // AND
            .put("sortOptions", JSONObject().put("sortField", sort.field).put("isAscending", sort.ascending))
            .put("limitTo", 0)
    }

    companion object {
        // SeriesFilterField
        const val FIELD_NAME = 1
        const val FIELD_COLLECTIONS = 7
        const val FIELD_WRITERS = 17
        const val FIELD_GENRES = 18
        const val FIELD_LIBRARIES = 19
        const val FIELD_READ_PROGRESS = 20
        const val FIELD_FORMATS = 21

        // FilterComparison
        const val EQUAL = 0
        const val GREATER_THAN = 1
        const val CONTAINS = 5
        const val MATCHES = 7
        const val NOT_CONTAINS = 8

        private fun stmt(field: Int, comparison: Int, value: String) =
            JSONObject().put("field", field).put("comparison", comparison).put("value", value)
    }
}
