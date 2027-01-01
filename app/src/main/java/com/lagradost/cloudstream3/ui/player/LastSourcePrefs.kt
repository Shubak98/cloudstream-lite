package com.lagradost.cloudstream3.ui.player

import android.content.Context
import androidx.preference.PreferenceManager
import java.util.Locale

internal object LastSourcePrefs {
    private const val GLOBAL_SOURCE_KEY = "last_working_source_global"
    private const val PROVIDER_SOURCE_KEY_PREFIX = "last_working_source_"
    private val qualitySuffix = Regex("""[\s\-_:]*(?:\d{3,4}p|[248]k)\s*$""", RegexOption.IGNORE_CASE)

    fun remember(context: Context, providerApiName: String?, sourceName: String?) {
        val normalizedSource = sourceName?.let(::normalizeSource).orEmpty()
        if (normalizedSource.isBlank()) return

        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val editor = preferences.edit().putString(GLOBAL_SOURCE_KEY, normalizedSource)
        providerApiName?.trim()?.takeIf(String::isNotEmpty)?.let { apiName ->
            editor.putString(providerKey(apiName), normalizedSource)
        }
        editor.apply()
    }

    fun prioritize(
        context: Context,
        providerApiName: String?,
        links: List<DisplayLink>
    ): List<DisplayLink> {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val providerSource = providerApiName?.trim()?.takeIf(String::isNotEmpty)
            ?.let { preferences.getString(providerKey(it), null) }
        prioritizeBySource(links, providerSource)?.let { return it }

        return prioritizeBySource(links, preferences.getString(GLOBAL_SOURCE_KEY, null)) ?: links
    }

    private fun prioritizeBySource(
        links: List<DisplayLink>,
        savedSource: String?
    ): List<DisplayLink>? {
        val normalizedSource = savedSource?.let(::normalizeSource)?.takeIf(String::isNotBlank)
            ?: return null
        val (matchingLinks, otherLinks) = links.partition { displayLink ->
            displayLink.shouldUseLink && displayLink.matchesSource(normalizedSource)
        }
        return if (matchingLinks.isEmpty()) null else matchingLinks + otherLinks
    }

    private fun DisplayLink.matchesSource(savedSource: String): Boolean {
        val (extractorLink, uri) = link
        return listOfNotNull(
            extractorLink?.source,
            extractorLink?.name,
            uri?.name
        ).any { candidate ->
            val normalizedCandidate = normalizeSource(candidate)
            normalizedCandidate == savedSource ||
                normalizedCandidate.startsWith(savedSource) ||
                normalizedCandidate.contains(savedSource)
        }
    }

    private fun normalizeSource(source: String): String {
        return source.trim()
            .replace(qualitySuffix, "")
            .trim()
            .trimEnd('-', '_', ':')
            .trim()
            .lowercase(Locale.ROOT)
    }

    private fun providerKey(providerApiName: String): String =
        "$PROVIDER_SOURCE_KEY_PREFIX$providerApiName"
}
