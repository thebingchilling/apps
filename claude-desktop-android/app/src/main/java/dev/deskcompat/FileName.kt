package dev.deskcompat

import java.net.URLDecoder

// Android's own guess trades .apk for .txt when a server calls the file plain text, and cannot read filename*= at this target version.
object FileName {
    private val star = Regex("""filename\*\s*=\s*([\w-]+)'[^']*'([^;\s]+)""", RegexOption.IGNORE_CASE)
    private val plain = Regex("""filename\s*=\s*(?:"((?:[^"\\]|\\.)*)"|([^;\s]+))""", RegexOption.IGNORE_CASE)

    fun clean(s: String) = s.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trimStart('.').let { if (it.length <= 120) it else { val e = it.substringAfterLast('.', "").take(16); if (e.isEmpty()) it.take(120) else it.take(119 - e.length) + "." + e } }

    fun of(url: String, header: String?, link: String?, ext: String?): String {
        val h = header.orEmpty()
        val given = star.find(h)?.let { m -> decode(m.groupValues[2], m.groupValues[1]) } ?: plain.find(h)?.let { m -> m.groupValues[1].replace(Regex("""\\(.)"""), "$1").ifEmpty { m.groupValues[2] } }
        for (n in listOf(given, link)) if (n != null) clean(n.substringAfterLast('/')).let { if (it.isNotEmpty()) return it }
        val u = url.substringBefore('#'); val path = u.substringAfter('?', "").split('&').firstOrNull { it.startsWith("path=") }?.substring(5) ?: u.substringBefore('?').substringAfter("://").substringAfter('/', "")
        val n = clean((decode(path, "UTF-8") ?: path).trimEnd('/').substringAfterLast('/')).ifEmpty { "download" }
        return if ('.' in n || ext == null) n else "$n.$ext"
    }
    private fun decode(s: String, charset: String) = runCatching { URLDecoder.decode(s.replace("+", "%2B"), charset) }.getOrNull()
}
