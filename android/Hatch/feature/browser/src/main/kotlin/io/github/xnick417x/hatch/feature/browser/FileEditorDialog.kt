package io.github.xnick417x.hatch.feature.browser

import io.github.xnick417x.hatch.ui.components.findMatches as sharedFindMatches
import io.github.xnick417x.hatch.ui.components.isEditableTextFile as sharedIsEditableTextFile
import io.github.xnick417x.hatch.ui.components.isHtmlFile as sharedIsHtmlFile

internal fun isHtmlFile(name: String): Boolean = sharedIsHtmlFile(name)

internal fun isEditableTextFile(name: String): Boolean = sharedIsEditableTextFile(name)

internal fun findMatches(text: String, query: String): List<Int> = sharedFindMatches(text, query)
