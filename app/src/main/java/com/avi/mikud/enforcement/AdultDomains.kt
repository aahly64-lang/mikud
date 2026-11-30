package com.avi.mikud.enforcement

/**
 * A compact built-in list for the optional adult-content filter. It works offline. It is intentionally
 * conservative to avoid blocking medical / educational sites; users can add domains and exceptions.
 */
object AdultDomains {
    val DOMAINS: Set<String> = setOf(
        "pornhub.com", "xvideos.com", "xnxx.com", "xhamster.com", "redtube.com", "youporn.com", "tube8.com",
        "spankbang.com", "eporner.com", "tnaflix.com", "drtuber.com", "txxx.com", "hclips.com", "porntrex.com",
        "beeg.com", "motherless.com", "youjizz.com", "sunporno.com", "porn.com", "pornhd.com", "4tube.com",
        "fuq.com", "hqporner.com", "daftsex.com", "thumbzilla.com", "porntube.com", "pornone.com", "ixxx.com",
        "brazzers.com", "bangbros.com", "realitykings.com", "naughtyamerica.com", "mofos.com", "digitalplayground.com",
        "onlyfans.com", "fansly.com", "manyvids.com", "chaturbate.com", "stripchat.com", "bongacams.com",
        "livejasmin.com", "cam4.com", "camsoda.com", "myfreecams.com", "flirt4free.com", "imlive.com",
        "rule34.xxx", "e-hentai.org", "nhentai.net", "hentaihaven.xxx", "hanime.tv", "gelbooru.com",
        "literotica.com", "adultfriendfinder.com", "fling.com", "ashleymadison.com", "erome.com", "thisvid.com",
        "xtube.com", "slutload.com", "nuvid.com", "empflix.com", "pornerbros.com", "alohatube.com", "pornoxo.com",
        "vporn.com", "anysex.com", "sex.com", "xxx.com", "playboy.com", "metart.com", "hegre.com", "javhd.com",
        "javlibrary.com", "missav.com", "jable.tv", "avgle.com", "hitomi.la", "pururin.to", "f95zone.to",
    )
    /** Adult top-level domains: anything under them is blocked. */
    val TLDS: Set<String> = setOf("xxx", "porn", "sex", "adult")

    /** Matched against the host name. */
    val KEYWORDS: List<String> = listOf("porn", "xxx", "hentai", "xvideo", "sexcam", "nsfw", "pornhub", "xnxx", "redtube", "onlyfans")

    /**
     * Matched against the decoded page path + search query, after turning punctuation into spaces
     * (so "/videos/real-gay-porn?q=..." becomes " videos real gay porn q "). Chosen so that health,
     * education and recovery pages ("sex education", "sexual health") don't match.
     */
    val PATH_KEYWORDS: List<String> = listOf(
        "porn", "xxx", "hentai", "nsfw", "xvideos", "xnxx", "onlyfans", "pornhub", "redtube", "xhamster",
        " sex video", " sex videos", " sex tube", " sex cam", " sex chat", " sexcam", " camgirl", " cam girl",
        " nude", " nudes", " naked girl", " naked women", " naked men", " milf", " blowjob", " hardcore sex",
        " gay sex", " lesbian sex", " anal sex", " erotic", " stripchat", " chaturbate", " rule34", " r34 ",
        " gonewild", " gone wild", " boobs", " tits ", " pussy", " dick pic", " sexy girl", " hot girls",
        "פורנו", " סרטי סקס", " סרט סקס", " סקס חינם", " עירום", " עירומות", " ערומות", " ארוטי",
    )

    @Volatile private var full: Set<String>? = null

    /** The bundled list (~50,000 domains, refreshed at every build) plus the built-in core, loaded once. */
    fun all(context: android.content.Context): Set<String> {
        full?.let { return it }
        synchronized(this) {
            full?.let { return it }
            val out = HashSet<String>(65_536)
            out += DOMAINS; out += TLDS
            runCatching {
                context.assets.open("adult_domains.txt.gz").use { raw ->
                    java.util.zip.GZIPInputStream(raw).bufferedReader().forEachLine { l -> if (l.isNotBlank()) out += l.trim() }
                }
            }
            full = out
            return out
        }
    }
}
