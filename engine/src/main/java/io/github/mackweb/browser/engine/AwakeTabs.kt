package io.github.mackweb.browser.engine

/** How many pages keep a running WebView when many tabs are open, and which of them go to sleep first. */
object AwakeTabs {
    private const val HALF_GIB = 512L shl 20

    /**
     * Awake pages for a device with [totalMemBytes] of memory, as Android reports it (a phone sold with 4 GB reports less).
     * Starting values, not measurements.
     */
    fun limit(totalMemBytes: Long, lowRam: Boolean): Int = when {
        lowRam || totalMemBytes < 6 * HALF_GIB -> 2
        totalMemBytes < 9 * HALF_GIB -> 3
        totalMemBytes < 13 * HALF_GIB -> 5
        totalMemBytes < 18 * HALF_GIB -> 7
        else -> 10
    }

    /** An awake page. [lastUsed] grows with time; a [protected] one is in use in a way sleep would break. */
    data class Candidate(val id: Int, val lastUsed: Long, val protected: Boolean, val pinned: Boolean)

    /**
     * The ids to put to sleep so that no more than [limit] of [awake] stay: never a protected one, pinned ones last, the longest
     * unused first. Protected pages count towards the limit and may exceed it.
     */
    fun toSleep(awake: List<Candidate>, limit: Int): List<Int> {
        val over = awake.size - limit
        if (over <= 0) return emptyList()
        return awake.filterNot { it.protected }.sortedWith(compareBy<Candidate>({ it.pinned }, { it.lastUsed })).take(over).map { it.id }
    }
}

/**
 * What a page is asked before it is put to sleep: sleeping loses what was typed and not sent, and a window that still knows its
 * opener (a sign-in window) loses the way back. Each question answers `true` or `false`; anything else keeps the page awake.
 * Frames and shadow trees are not looked into.
 */
object UnsentInput {
    /** Runs at document start: remembers that the user, not a script, changed something in this document. */
    const val MARK = "(function(){if(window.__mdxTyped!==undefined)return;" +
        "Object.defineProperty(window,'__mdxTyped',{value:false,writable:true,enumerable:false,configurable:true});" +
        "addEventListener('input',function(e){if(e.isTrusted)window.__mdxTyped=true},true)})()"

    /**
     * True for a window with an opener, or with typed input still in a field. Without [MARK] in the page (an old WebView) a field
     * that differs from how the page made it counts as typed.
     */
    const val ASK = "(function(){if(window.opener)return true;var t=window.__mdxTyped;if(t===false)return false;" +
        "var f=document.querySelectorAll('input,textarea,select');for(var i=0;i<f.length;i++){var e=f[i];" +
        "if(e.tagName==='SELECT'){var o=e.options,d=false,j;for(j=0;j<o.length;j++)if(o[j].defaultSelected)d=true;" +
        "for(j=0;j<o.length;j++)if(o[j].selected!==(d||e.multiple?o[j].defaultSelected:j===0))return true;continue}" +
        "var k=e.type;if(k==='hidden'||k==='submit'||k==='button'||k==='reset'||k==='image')continue;" +
        "if(k==='checkbox'||k==='radio'){if(e.checked!==e.defaultChecked)return true;continue}" +
        "if(k==='file'){if(e.files&&e.files.length)return true;continue}" +
        "if(k==='range'||k==='color'){if(e.hasAttribute('value')&&e.value!==e.defaultValue)return true;continue}" +
        // A framework may copy every keystroke into defaultValue, so after typing any filled field counts.
        "if(e.value!==e.defaultValue||(t===true&&e.value))return true}" +
        "var c=document.querySelectorAll('[contenteditable=\"\"],[contenteditable=\"true\"],[contenteditable=\"plaintext-only\"]');" +
        "for(var n=0;n<c.length;n++)if((c[n].textContent||'').trim())return true;return false})()"

    /** Asked of a window a page opened, before that page is put to sleep. */
    const val HAS_OPENER = "!!window.opener"

    /** Only a plain "false" lets a page sleep: no answer, or an error, keeps it awake. */
    fun allowsSleep(answer: String?) = answer == "false"
}
