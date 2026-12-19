package com.bhuvan.dox.ui.reader

import android.content.Context
import android.graphics.Typeface

/**
 * Shared Office font-family mapper & cached Android [Typeface] loader.
 *
 * Maps Microsoft Office / Google Slides fonts to Dox's bundled metric-compatible
 * TTFs in `assets/fonts/` (`Carlito`, `Caladea`, `LiberationSans`, `LiberationSansNarrow`,
 * `LiberationSerif`, `LiberationMono`).
 */
object OfficeFonts {

    fun assetFileName(officeFont: String, bold: Boolean, italic: Boolean): String {
        val base = when (officeFont.trim().lowercase()) {
            "calibri", "calibri light", "aptos", "aptos narrow", "aptos display", "carlito" -> "Carlito"
            "cambria", "georgia", "caladea" -> "Caladea"
            "arial narrow", "liberation sans narrow" -> "LiberationSansNarrow"
            "times new roman", "times", "garamond", "palatino", "liberation serif" -> "LiberationSerif"
            "courier new", "courier", "consolas", "lucida console", "liberation mono" -> "LiberationMono"
            else -> "LiberationSans" // Arial, Helvetica, Segoe UI, Verdana, Tahoma, Roboto, fallback
        }
        val suffix = when {
            bold && italic -> "BoldItalic"
            bold -> "Bold"
            italic -> "Italic"
            else -> "Regular"
        }
        return "$base-$suffix.ttf"
    }
}

/** Thread-safe in-memory cache of loaded [Typeface]s from `assets/fonts/`. */
class OfficeTypefaceCache(private val context: Context) {
    private val map = HashMap<String, Typeface>()

    fun get(officeFont: String, bold: Boolean, italic: Boolean): Typeface {
        val fileName = OfficeFonts.assetFileName(officeFont, bold, italic)
        synchronized(map) {
            return map.getOrPut(fileName) {
                runCatching {
                    Typeface.createFromAsset(context.assets, "fonts/$fileName")
                }.getOrElse {
                    val style = when {
                        bold && italic -> Typeface.BOLD_ITALIC
                        bold -> Typeface.BOLD
                        italic -> Typeface.ITALIC
                        else -> Typeface.NORMAL
                    }
                    Typeface.create(Typeface.SANS_SERIF, style)
                }
            }
        }
    }
}
