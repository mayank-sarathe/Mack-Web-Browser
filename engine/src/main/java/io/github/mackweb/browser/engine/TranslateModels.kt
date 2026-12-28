package io.github.mackweb.browser.engine

import org.json.JSONException
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.net.URISyntaxException
import java.security.MessageDigest

/**
 * The language models of the on-device translator (Mozilla's Bergamot): the pinned catalogue shipped in the app, which models a
 * translation needs, the only address they are downloaded from, how a download is checked, and what the translator's own hidden
 * page may load. Every model goes to or from English, so two other languages are translated through English.
 */
object TranslateModels {
    const val HOST = "firefox-settings-attachments.cdn.mozilla.net"
    const val PIVOT = "en"
    /** The origin of the hidden translator page: nothing is really served from there, the app answers every request itself. */
    const val ORIGIN = "https://appassets.androidplatform.net"
    private const val MAX_FILE = 200L * 1024 * 1024

    data class ModelFile(val type: String, val name: String, val location: String, val size: Long, val sha256: String, val rawSize: Long, val rawSha256: String)

    data class Model(val from: String, val to: String, val files: List<ModelFile>) {
        /** What the translator calls it, and the folder it is kept in. */
        val key get() = "$from>$to"
        val folder get() = "$from-$to"
        val downloadSize get() = files.sumOf { it.size }
        val diskSize get() = files.sumOf { it.rawSize }
        /** The language that is not English. */
        val language get() = if (from == PIVOT) to else from
    }

    class Catalogue(val models: List<Model>) {
        private val byFolder = models.associateBy { it.folder }
        /** The languages that can be translated both ways, and English. */
        val languages: List<String> = models.map { it.language }.distinct()
            .filter { byFolder.containsKey("$it-$PIVOT") && byFolder.containsKey("$PIVOT-$it") } + PIVOT

        /** The models that translate [source] into [target], in the order they are used; null when that cannot be done. */
        fun plan(source: String, target: String): List<Model>? {
            if (source == target || source !in languages || target !in languages) return null
            val pairs = if (source == PIVOT || target == PIVOT) listOf(source to target) else listOf(source to PIVOT, PIVOT to target)
            return pairs.map { byFolder["${it.first}-${it.second}"] ?: return null }
        }

        fun model(folder: String): Model? = byFolder[folder]
    }

    private val NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")
    private val CODE = Regex("[a-z]{2,3}(-[A-Z][a-z]{3})?")
    private val LOCATION = Regex("main-workspace/translations-models-v2/[A-Za-z0-9][A-Za-z0-9._-]*\\.zst")
    private val SHA = Regex("[0-9a-f]{64}")
    private val TYPES = setOf("model", "lex", "vocab", "srcvocab", "trgvocab")

    /** The catalogue file of the app (tools/translate-catalogue.py). A model with anything unexpected in it is left out. */
    fun parse(json: String): Catalogue {
        val models = ArrayList<Model>()
        try {
            val list = JSONObject(json).getJSONArray("models")
            for (i in 0 until list.length()) {
                val m = list.getJSONObject(i)
                val from = m.getString("from")
                val to = m.getString("to")
                val array = m.getJSONArray("files")
                val files = List(array.length()) { n ->
                    val f = array.getJSONObject(n)
                    ModelFile(f.getString("type"), f.getString("name"), f.getString("location"), f.getLong("size"), f.getString("sha256"), f.getLong("rawSize"), f.getString("rawSha256"))
                }
                val types = files.map { it.type }.toSet()
                val whole = "model" in types && "lex" in types && ("vocab" in types || ("srcvocab" in types && "trgvocab" in types))
                val pair = CODE.matches(from) && CODE.matches(to) && from != to && (from == PIVOT || to == PIVOT)
                if (pair && whole && types.size == files.size && files.all { valid(it) }) models.add(Model(from, to, files))
            }
        } catch (_: JSONException) {
            return Catalogue(emptyList())
        }
        return Catalogue(models)
    }

    private fun valid(f: ModelFile) = f.type in TYPES && NAME.matches(f.name) && LOCATION.matches(f.location) &&
        f.size in 1..MAX_FILE && f.rawSize in 1..MAX_FILE && SHA.matches(f.sha256) && SHA.matches(f.rawSha256)

    /** Where a model file is downloaded from (a zstd-compressed attachment on Mozilla's server). */
    fun url(file: ModelFile) = "https://$HOST/${file.location}"

    /** The only addresses a model may come from: https on Mozilla's attachment host, nothing added to it. */
    fun allowed(url: String): Boolean {
        val u = try { URI(url) } catch (_: URISyntaxException) { return false }
        return u.scheme == "https" && u.rawAuthority == HOST && u.rawQuery == null && u.rawFragment == null && !u.path.orEmpty().contains("..")
    }

    /**
     * Copies [input] to [output] and answers whether it was exactly [size] bytes with this SHA-256. Stops, answering false, as soon
     * as there is more than that or [stopped] says so.
     */
    fun copyVerified(input: InputStream, output: OutputStream, size: Long, sha256: String, stopped: () -> Boolean = { false }, progress: (Long) -> Unit = {}): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            if (stopped()) return false
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > size) return false
            digest.update(buffer, 0, n)
            output.write(buffer, 0, n)
            progress(total)
        }
        return total == size && digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) } == sha256
    }

    /** The files of the translator page in the app's assets. */
    private val PAGE_FILES = setOf("translator.html", "page.js", "worker.js", "bergamot-translator.js", "bergamot-translator.wasm")

    sealed class Served {
        data class Asset(val name: String) : Served()
        data class Downloaded(val folder: String, val name: String) : Served()
    }

    /** What the hidden translator page gets for [url]; null for everything else, which is refused. */
    fun served(url: String, catalogue: Catalogue): Served? {
        if (!url.startsWith("$ORIGIN/")) return null
        val parts = url.removePrefix("$ORIGIN/").split('/')
        return when {
            parts.size == 2 && parts[0] == "translate" && parts[1] in PAGE_FILES -> Served.Asset(parts[1])
            parts.size == 3 && parts[0] == "models" -> catalogue.model(parts[1])
                ?.takeIf { model -> model.files.any { it.name == parts[2] } }?.let { Served.Downloaded(parts[1], parts[2]) }
            else -> null
        }
    }
}
