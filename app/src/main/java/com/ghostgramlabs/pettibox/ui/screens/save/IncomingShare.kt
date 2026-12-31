package com.ghostgramlabs.pettibox.ui.screens.save

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Parcelable
import androidx.compose.runtime.saveable.Saver

data class IncomingShare(
    val text: String? = null,
    val urls: List<String> = emptyList(),
    val imageUris: List<Uri> = emptyList(),
    val fileUris: List<Uri> = emptyList(),
    val mimeType: String? = null,
    /** Package of the app that shared this, when Android tells us (Activity.referrer). */
    val senderPackage: String? = null,
    /** Collection to start with picked: the one the user pressed "+" in. */
    val categoryId: String? = null
) {
    val hasAnything: Boolean
        get() = !text.isNullOrBlank() || urls.isNotEmpty() || imageUris.isNotEmpty() || fileUris.isNotEmpty()

    companion object {
        /**
         * Keeps an open Save sheet's share across rotation and process
         * recreation (rememberSaveable). Null isn't saved, so it restores
         * as "no sheet open".
         */
        val Saver: Saver<IncomingShare?, Any> = Saver(
            save = { share ->
                share?.let {
                    arrayListOf(
                        it.text, ArrayList(it.urls),
                        ArrayList(it.imageUris.map(Uri::toString)), ArrayList(it.fileUris.map(Uri::toString)),
                        it.mimeType, it.senderPackage, it.categoryId
                    )
                }
            },
            restore = { saved ->
                @Suppress("UNCHECKED_CAST")
                val v = saved as List<Any?>
                IncomingShare(
                    text = v[0] as String?,
                    urls = v[1] as List<String>,
                    imageUris = (v[2] as List<String>).map(Uri::parse),
                    fileUris = (v[3] as List<String>).map(Uri::parse),
                    mimeType = v[4] as String?,
                    senderPackage = v[5] as String?,
                    categoryId = v[6] as String?
                )
            }
        )

        fun from(intent: Intent?): IncomingShare {
            if (intent == null) return IncomingShare()
            val mime = intent.type
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
            // Text highlighted in another app and sent via the selection
            // toolbar (ACTION_PROCESS_TEXT) arrives here instead of EXTRA_TEXT.
            val processText = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            val combinedText = listOfNotNull(subject, text, processText).joinToString("\n").ifBlank { null }
            val urls = combinedText?.let { extractUrls(it) }.orEmpty()

            val streamUris: List<Uri> = when (intent.action) {
                Intent.ACTION_SEND -> listOfNotNull(intent.parcelable<Uri>(Intent.EXTRA_STREAM))
                Intent.ACTION_SEND_MULTIPLE ->
                    intent.parcelableArrayList<Uri>(Intent.EXTRA_STREAM).orEmpty()
                else -> emptyList()
            }
            val imageUris = if (mime?.startsWith("image/") == true) streamUris else emptyList()
            val fileUris = if (mime?.startsWith("image/") != true) streamUris else emptyList()

            return IncomingShare(
                text = combinedText,
                urls = urls,
                imageUris = imageUris,
                fileUris = fileUris,
                mimeType = mime
            )
        }

        private fun extractUrls(s: String): List<String> {
            val regex = Regex("https?://[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]+", RegexOption.IGNORE_CASE)
            return regex.findAll(s).map { it.value }.toList()
        }

        @Suppress("DEPRECATION", "UNCHECKED_CAST")
        private inline fun <reified T : Parcelable> Intent.parcelable(name: String): T? =
            if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(name, T::class.java)
            else getParcelableExtra(name) as? T

        @Suppress("DEPRECATION")
        private inline fun <reified T : Parcelable> Intent.parcelableArrayList(name: String): ArrayList<T>? =
            if (Build.VERSION.SDK_INT >= 33) getParcelableArrayListExtra(name, T::class.java)
            else getParcelableArrayListExtra<T>(name)
    }
}
