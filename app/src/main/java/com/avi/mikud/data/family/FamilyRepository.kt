package com.avi.mikud.data.family

import com.avi.mikud.data.db.AuditEntity
import com.avi.mikud.data.db.MiscDao
import com.avi.mikud.data.prefs.StateStore
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.domain.security.PinHasher
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import javax.inject.Inject
import javax.inject.Singleton

@Serializable data class ParentLink(val familyId: String, val parentKey: String, val name: String, val emailHint: String = "")
@Serializable data class ChildLink(
    val familyId: String, val deviceId: String, val deviceKey: String,
    val parentName: String, val childName: String, val backup: String? = null, val emailHint: String = "",
)
data class PendingRequest(val id: String, val childName: String, val minutes: Int, val reason: String)

/**
 * Parent mode. The parent's phone creates a family (name, recovery email, backup password) and shows a
 * short family code; the child's phone types it once. The child asks for free time, the parent approves
 * from the email (or inside Mikud), and the child's phone releases its blocks for that time.
 * The backup password (checked on the child's phone, also offline) and an emailed code open the child's
 * Mikud settings for 15 minutes.
 */
@Singleton
class FamilyRepository @Inject constructor(
    private val api: FamilyApi,
    private val store: StateStore,
    private val rules: RuleStore,
    private val misc: MiscDao,
) {
    private val json = Json { ignoreUnknownKeys = true }
    val configured get() = api.configured

    private suspend fun log(msg: String) = misc.log(AuditEntity(ts = System.currentTimeMillis(), type = "FAMILY", message = msg))

    suspend fun parent(): ParentLink? = store.getSecret("fam_parent")?.let { runCatching { json.decodeFromString(ParentLink.serializer(), it) }.getOrNull() }
    suspend fun child(): ChildLink? = store.getSecret("fam_child")?.let { runCatching { json.decodeFromString(ChildLink.serializer(), it) }.getOrNull() }
    private suspend fun saveParent(p: ParentLink?) = store.putSecret("fam_parent", p?.let { json.encodeToString(ParentLink.serializer(), it) })
    private suspend fun saveChild(c: ChildLink?) = store.putSecret("fam_child", c?.let { json.encodeToString(ChildLink.serializer(), it) })
    private suspend fun setRole(role: String) = store.updateSettings { it.copy(familyRole = role) }

    private fun backupJson(password: String) = buildJsonObject { put("h", JsonPrimitive(PinHasher.hash(password))) }

    // ------------------------------------------------------------ parent

    suspend fun createFamily(name: String, email: String, password: String): String? {
        val r = api.call("createFamily", "parentName" to name, "email" to email, "backup" to backupJson(password))
        if (!r.ok) return r.error
        val link = ParentLink(r.str("familyId")!!, r.str("parentKey")!!, name, hint(email))
        saveParent(link); setRole("parent"); log("family created")
        return null
    }

    suspend fun testEmail(): String? { val p = parent() ?: return "auth"; return api.call("testEmail", *pAuth(p)).error }

    /** A new 6-digit family code and when it expires. */
    suspend fun familyCode(): Pair<String, Long>? {
        val p = parent() ?: return null
        val r = api.call("familyCode", *pAuth(p))
        return if (r.ok) r.str("code")!! to (r.str("expiresAt")?.toDoubleOrNull()?.toLong() ?: (System.currentTimeMillis() + 600_000)) else null
    }

    /** Open requests (null = couldn't reach the server) and the children's names. */
    suspend fun parentState(): Pair<List<PendingRequest>, List<String>>? {
        val p = parent() ?: return null
        val r = api.call("parentState", *pAuth(p))
        if (!r.ok) return null
        val reqs = r.body!!["requests"]?.jsonArray.orEmpty().map { e ->
            val o = e.jsonObject
            PendingRequest(o.s("id"), o.s("childName"), o.s("minutes").toDoubleOrNull()?.toInt() ?: 15, o.s("reason"))
        }
        val kids = r.body["children"]?.jsonArray.orEmpty().map { it.jsonObject.s("name") }
        return reqs to kids
    }

    suspend fun decide(requestId: String, approve: Boolean): String? {
        val p = parent() ?: return "auth"
        return api.call("decide", *pAuth(p), "requestId" to requestId, "approve" to approve).error
    }

    suspend fun setBackupPassword(password: String): String? {
        val p = parent() ?: return "auth"
        return api.call("setBackup", *pAuth(p), "backup" to backupJson(password)).error
    }

    suspend fun restoreSend(email: String): String? = api.call("restoreSend", "email" to email).error

    suspend fun restoreVerify(email: String, code: String): String? {
        val r = api.call("restoreVerify", "email" to email, "code" to code)
        if (!r.ok) return r.error
        saveParent(ParentLink(r.str("familyId")!!, r.str("parentKey")!!, r.str("parentName").orEmpty(), hint(email)))
        setRole("parent"); log("parent restored by email")
        return null
    }

    suspend fun leaveAsParent() { saveParent(null); if (child() == null) setRole("") }

    // ------------------------------------------------------------ child

    /** Joins a family. Replacing an existing parent needs the parent's OK first (backup password / email code). */
    suspend fun join(code: String, childName: String): String? {
        if (child() != null && rules.protectionActive()) return "protected"
        val digits = code.filter { it.isDigit() }
        var r = api.call("joinFamily", "code" to digits, "childName" to childName)
        // Parent phones before 1.2.3 drew "123 456" as "456 123" in Hebrew; accept the code read that way too.
        if (r.error == "bad_code" && digits.length == 6) r = api.call("joinFamily", "code" to digits.substring(3) + digits.substring(0, 3), "childName" to childName)
        if (!r.ok) return r.error
        val link = ChildLink(r.str("familyId")!!, r.str("deviceId")!!, r.str("deviceKey")!!, r.str("parentName").orEmpty(), childName,
            r.obj("backup")?.get("h")?.jsonPrimitive?.contentOrNull)
        saveChild(link); setRole("child"); store.putString("fam_req", null); log("joined family")
        return null
    }

    suspend fun requestRelease(minutes: Int, reason: String): String? {
        val c = child() ?: return "auth"
        val r = api.call("requestRelease", *cAuth(c), "minutes" to minutes, "reason" to reason)
        if (!r.ok) return r.error
        store.putString("fam_req", r.str("requestId")); log("release requested ($minutes min)")
        return null
    }

    /** "pending" / "approved" / "denied" / "expired", or null when there is no open request. */
    suspend fun currentRequestStatus(): String? = store.getString("fam_req_status")

    /**
     * Syncs with the server: backup password and the open request. An approval starts the free time once.
     * Returns the request status (or null without a request / when offline).
     */
    suspend fun sync(): String? {
        val c = child() ?: return null
        val rid = store.getString("fam_req")
        val r = api.call("childSync", *cAuth(c), "requestId" to rid)
        if (!r.ok) {
            if (r.error == "auth") { saveChild(null); setRole("") ; log("removed from family by parent") }
            return null
        }
        val backup = r.obj("backup")?.get("h")?.jsonPrimitive?.contentOrNull
        if (backup != c.backup || r.str("emailHint") != c.emailHint) saveChild(c.copy(backup = backup, emailHint = r.str("emailHint").orEmpty(), parentName = r.str("parentName") ?: c.parentName))
        val req = r.obj("request") ?: return null
        val status = req.s("status")
        store.putString("fam_req_status", status)
        if (status == "approved" && rid != null) {
            val minutes = req.s("minutes").toDoubleOrNull()?.toInt() ?: 15
            store.putString("fam_req", null)
            store.updateSettings { it.copy(familyReleaseUntil = System.currentTimeMillis() + minutes * 60_000L) }
            log("release approved ($minutes min)")
        } else if (status == "denied" || status == "expired") store.putString("fam_req", null)
        return status
    }

    suspend fun hasOpenRequest() = store.getString("fam_req") != null

    /** The backup password, checked on this phone (works offline). Opens Mikud's settings for 15 minutes. */
    suspend fun unlockWithBackup(password: String): Boolean {
        val h = child()?.backup ?: return false
        if (!PinHasher.verify(password, h)) { log("wrong backup password"); return false }
        unlockSettings(); log("opened with backup password")
        return true
    }

    suspend fun sendRecoveryCode(): Pair<String?, String> {
        val c = child() ?: return "auth" to ""
        val r = api.call("childRecoverySend", *cAuth(c))
        return r.error to (r.str("emailHint") ?: c.emailHint)
    }

    suspend fun verifyRecoveryCode(code: String): String? {
        val c = child() ?: return "auth"
        val r = api.call("childRecoveryVerify", *cAuth(c), "code" to code.filter { it.isDigit() })
        if (!r.ok) return r.error
        unlockSettings(); log("opened with emailed code")
        return null
    }

    /** Leaves parent mode on this phone – only while the settings are open (parent's OK). */
    suspend fun leaveAsChild(): String? {
        if (rules.protectionActive()) return "protected"
        saveChild(null); setRole(if (parent() != null) "parent" else ""); log("left family")
        return null
    }

    private suspend fun unlockSettings() = store.updateSettings { it.copy(protectionUnlockedUntil = System.currentTimeMillis() + 15 * 60_000L) }

    private fun pAuth(p: ParentLink) = arrayOf<Pair<String, Any?>>("familyId" to p.familyId, "parentKey" to p.parentKey)
    private fun cAuth(c: ChildLink) = arrayOf<Pair<String, Any?>>("familyId" to c.familyId, "deviceId" to c.deviceId, "deviceKey" to c.deviceKey)
    private fun kotlinx.serialization.json.JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun hint(email: String) = email.trim().lowercase().split("@").let { if (it.size == 2) it[0].take(2) + "•••@" + it[1] else email }
}
