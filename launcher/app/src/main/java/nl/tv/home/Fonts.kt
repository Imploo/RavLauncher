package nl.tv.home

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.widget.TextView

/** The launcher's fonts (easter egg: hold OK on the settings button). Shared with the screensaver. */
object Fonts {
    class Choice(val name: String, val res: Int, val variation: String?)

    val LIST = listOf(
        Choice("Lexend Exa", R.font.lexend_exa, "'wght' 300"),
        Choice("Unbounded Light", R.font.unbounded, "'wght' 300"),
        Choice("Unbounded ExtraLight", R.font.unbounded, "'wght' 200"),
        Choice("Unbounded Regular", R.font.unbounded, "'wght' 400"),
        Choice("Krona One", R.font.krona_one, null),
        Choice("Michroma", R.font.michroma, null),
        Choice("Tektur", R.font.tektur, "'wght' 400, 'wdth' 125"),
        Choice("Sora", R.font.sora, "'wght' 300"),
        Choice("Outfit", R.font.outfit, "'wght' 300"),
        Choice("Syne", R.font.syne, "'wght' 500"),
    )

    const val PREF = "font3"

    fun current(ctx: Context): Choice =
        LIST[ctx.getSharedPreferences("home", Context.MODE_PRIVATE).getInt(PREF, 0).coerceIn(0, LIST.size - 1)]

    /** One typeface per choice, variation included: building it for every poster label is slow. Main thread only. */
    private val typefaces = HashMap<Choice, Typeface>()

    fun typeface(ctx: Context, choice: Choice): Typeface = typefaces.getOrPut(choice) {
        val base = ctx.resources.getFont(choice.res)
        if (choice.variation == null) base
        else Paint().apply { typeface = base; setFontVariationSettings(choice.variation) }.typeface ?: base
    }

    fun apply(ctx: Context, tv: TextView, choice: Choice = current(ctx)) {
        tv.typeface = typeface(ctx, choice)
    }
}
