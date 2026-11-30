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
    /** Matched against the host only (not the path), to reduce false positives. */
    val KEYWORDS: List<String> = listOf("porn", "xxx", "hentai", "xvideo", "sexcam", "nsfw")
}
