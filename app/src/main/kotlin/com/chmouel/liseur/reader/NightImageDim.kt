package com.chmouel.liseur.reader

import com.chmouel.liseur.data.settings.BrightnessSlot
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.data.settings.brightnessSlotFor
import java.util.Locale

private const val NIGHT_IMAGE_DIM_FACTOR = 0.65f
private const val DARK_IMAGE_DIM_FACTOR = 0.80f

fun imageDimFactor(
    theme: ReaderTheme,
    dimImagesInDark: Boolean,
    eInk: Boolean,
): Float = when {
    eInk || !dimImagesInDark || !theme.isDarkPage -> 1.0f
    brightnessSlotFor(theme) == BrightnessSlot.NIGHT -> NIGHT_IMAGE_DIM_FACTOR
    else -> DARK_IMAGE_DIM_FACTOR
}

object NightImageDim {
    const val STYLE_ATTR = "data-liseur-night-images"
    const val FULL_BRIGHTNESS_EPSILON = 0.995f

    fun scriptFor(factor: Float): String {
        val clamped = factor.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        if (clamped >= FULL_BRIGHTNESS_EPSILON) {
            return "(function(){" +
                "var parent=document.head||document.documentElement;" +
                "if(!parent||document.readyState==='loading')return 'loading';" +
                "var el=document.querySelector('style[$STYLE_ATTR=\"1\"]');" +
                "if(el&&el.parentNode)el.parentNode.removeChild(el);" +
                "return 'ok';" +
                "})();"
        }
        val factorStr = "%.2f".format(Locale.ROOT, clamped)
        val css = "img:not(svg img), video:not(svg video), svg:not(svg svg) { filter: brightness($factorStr) !important; }"
        return "(function(){" +
            "var parent=document.head||document.documentElement;" +
            "if(!parent||document.readyState==='loading')return 'loading';" +
            "var el=document.querySelector('style[$STYLE_ATTR=\"1\"]');" +
            "if(!el){" +
            "el=parent.namespaceURI?document.createElementNS(parent.namespaceURI,'style'):document.createElement('style');" +
            "el.setAttribute('$STYLE_ATTR','1');" +
            "parent.appendChild(el);" +
            "}" +
            "var css='$css';" +
            "if(el.textContent!==css)el.textContent=css;" +
            "return 'ok';" +
            "})();"
    }
}
