package com.avi.mikud.engine

import com.avi.mikud.enforcement.EscapeGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EscapeGuardTest {
    @Test fun updateIsAllowed() {
        assertFalse(EscapeGuard.isUninstallText("Mikud Do you want to update this app? Cancel Update"))
        assertFalse(EscapeGuard.isUninstallText("מיקוד האם ברצונך לעדכן את האפליקציה? ביטול עדכון"))
        assertFalse(EscapeGuard.isUninstallText("מיקוד האם להתקין את האפליקציה הזו? התקנה"))
        assertFalse(EscapeGuard.isUninstallText("Mikud Do you want to install this app? Install"))
    }
    @Test fun uninstallIsCaught() {
        assertTrue(EscapeGuard.isUninstallText("Mikud Do you want to uninstall this app? OK"))
        assertTrue(EscapeGuard.isUninstallText("מיקוד האם להסיר את ההתקנה של האפליקציה? אישור"))
        assertTrue(EscapeGuard.isUninstallText("מיקוד להסיר את האפליקציה?"))
    }
}
