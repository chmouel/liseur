package com.chmouel.liseur.reader

/**
 * Blurs the book page behind Focus Reading so it stays as context without
 * competing with the active sentence. Skipped on e-ink, where blur causes
 * full-screen grey ghosting.
 */
object FocusPageBlur {
    const val STYLE_ATTR = "data-liseur-focus-blur"

    fun shouldBlur(active: Boolean, eInk: Boolean): Boolean = active && !eInk

    fun scriptFor(blur: Boolean): String {
        if (!blur) {
            return "(function(){" +
                "var parent=document.head||document.documentElement;" +
                "if(!parent||document.readyState==='loading')return 'loading';" +
                "var el=document.querySelector('style[$STYLE_ATTR=\"1\"]');" +
                "if(el&&el.parentNode)el.parentNode.removeChild(el);" +
                "return 'ok';" +
                "})();"
        }
        val css = "body { filter: blur(12px) !important; }"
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
