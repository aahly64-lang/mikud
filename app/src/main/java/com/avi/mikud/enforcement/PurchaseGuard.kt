package com.avi.mikud.enforcement

/**
 * Recognises the Google Play purchase window by its activity class name. Google doesn't document these
 * names and may change them, so this is best effort; blocking the Play Store app itself is the reliable option.
 */
object PurchaseGuard {
    private const val PLAY = "com.android.vending"
    private val MARKERS = listOf(".billing.", "acquire", "purchase", "iabv3", "iab.", "buyflow", "checkout")

    fun isPurchaseWindow(pkg: String, cls: String?): Boolean {
        if (pkg != PLAY || cls.isNullOrEmpty()) return false
        val c = cls.lowercase()
        return MARKERS.any { c.contains(it) }
    }
}
