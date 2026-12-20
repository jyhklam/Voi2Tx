package com.jyhklam.voi2tx

import androidx.core.content.FileProvider

/**
 * FileProvider keeps each authority's folders in a static map, but Robolectric gives every test
 * a new files folder; clear it so a test sees its own folders, not the first test's.
 */
object FileProviderCache {
    fun reset() {
        val field = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        val cache = field.get(null) as MutableMap<*, *>
        synchronized(cache) { cache.clear() }
    }
}
