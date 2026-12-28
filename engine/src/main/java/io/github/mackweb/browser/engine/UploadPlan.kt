package io.github.mackweb.browser.engine

/** What the camera makes for a file field. The extension decides the type the file is handed to the page as. */
enum class CaptureKind(val prefix: String, val extension: String) { PHOTO("photo", "jpg"), VIDEO("video", "mp4") }

/** A way of filling a file field, as offered on the sheet. */
enum class UploadOption(val label: String) { TAKE_PHOTO("Take photo"), RECORD_VIDEO("Record video"), CHOOSE_FILE("Choose file") }

/**
 * What happens when a page asks for a file, decided from its `accept`, `capture` and `multiple` attributes. Pure.
 * Every plan carries the [mimes] and [multiple] of the file picker, which is also where a refused or missing camera leads.
 * All of it comes from the page, so anything that is not a type or an extension is ignored, and the number of entries is capped.
 */
sealed class UploadPlan {
    abstract val mimes: List<String>
    abstract val multiple: Boolean

    /** The camera at once: the field has `capture` and takes exactly one of the two things the camera makes. */
    data class Camera(val kind: CaptureKind, override val mimes: List<String>, override val multiple: Boolean) : UploadPlan()
    data class Sheet(val options: List<UploadOption>, override val mimes: List<String>, override val multiple: Boolean) : UploadPlan()
    data class Picker(override val mimes: List<String>, override val multiple: Boolean) : UploadPlan()

    companion object {
        private const val ANY = "*/*"
        private const val MAX_ENTRIES = 64
        private val MIME = Regex("[a-z0-9][a-z0-9!#$&^_.+-]{0,63}/(\\*|[a-z0-9][a-z0-9!#$&^_.+-]{0,126})")
        private val EXTENSION = Regex("\\.[a-z0-9_+-]{1,16}")
        /** Extensions whose types are named here whatever the phone's own table says (it knows some of them by another name). */
        private val KNOWN = mapOf(
            "jpg" to listOf("image/jpeg"), "jpeg" to listOf("image/jpeg"), "png" to listOf("image/png"), "gif" to listOf("image/gif"),
            "webp" to listOf("image/webp"), "heic" to listOf("image/heic"), "svg" to listOf("image/svg+xml"),
            "mp4" to listOf("video/mp4"), "mov" to listOf("video/quicktime"), "webm" to listOf("video/webm"),
            "pdf" to listOf("application/pdf"), "txt" to listOf("text/plain"), "csv" to listOf("text/csv", "text/comma-separated-values"),
        )

        /** [mimeForExtension] is the phone's table (extension without the dot). */
        fun of(accept: List<String>, capture: Boolean, multiple: Boolean, mimeForExtension: (String) -> String? = { null }): UploadPlan {
            val entries = accept.asSequence().flatMap { it.take(4000).split(',').asSequence() }
                .map { it.substringBefore(';').trim().lowercase() }.filter { it.isNotEmpty() }.take(MAX_ENTRIES)
            val types = LinkedHashSet<String>()
            var any = false
            var unknown = false // an extension no table knows: the picker must not hide the very file the page asked for
            for (e in entries) when {
                e == ANY -> any = true
                MIME.matches(e) -> types += e
                EXTENSION.matches(e) -> {
                    val ext = e.substring(1)
                    val found = KNOWN[ext].orEmpty() + listOfNotNull(mimeForExtension(ext)?.lowercase()?.takeIf { MIME.matches(it) })
                    if (found.isEmpty()) unknown = true else types += found
                }
            }
            val everything = any || (types.isEmpty() && !unknown)
            val mimes = if (everything || unknown) listOf(ANY) else types.toList()
            val camera = listOfNotNull(
                UploadOption.TAKE_PHOTO.takeIf { everything || "image/*" in types || "image/jpeg" in types },
                UploadOption.RECORD_VIDEO.takeIf { everything || "video/*" in types || "video/mp4" in types },
            )
            return when {
                camera.isEmpty() -> Picker(mimes, multiple)
                capture && camera.size == 1 -> Camera(if (camera[0] == UploadOption.TAKE_PHOTO) CaptureKind.PHOTO else CaptureKind.VIDEO, mimes, multiple)
                else -> Sheet(camera + UploadOption.CHOOSE_FILE, mimes, multiple)
            }
        }
    }
}
