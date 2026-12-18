package com.megaschedule.app.portal

import android.content.Context
import com.megaschedule.app.portal.core.CourseRef
import com.megaschedule.app.portal.core.Health
import com.megaschedule.app.portal.core.MachineState
import com.megaschedule.app.portal.core.Page
import com.megaschedule.app.portal.core.PortalRecord
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * On-device JSON store for normalized snapshots, per-course check status and
 * the state machine. No cookies or raw HTML are kept here.
 */
object PortalStore {
    data class CheckInfo(val at: Long, val state: String, val detail: String = "")
    data class Snapshot(val records: List<PortalRecord>, val pending: List<PortalRecord>)
    data class ChangeEntry(val at: Long, val text: String)

    data class State(
        var machine: MachineState = MachineState(),
        var courses: List<CourseRef> = emptyList(),
        var snapshots: MutableMap<String, Snapshot> = LinkedHashMap(),
        var checks: MutableMap<String, CheckInfo> = LinkedHashMap(),
        var lastKeepAliveAt: Long = 0L,
        var lastSweepAt: Long = 0L,
        var lastSweepAttemptAt: Long = 0L,
        var recentChanges: List<ChangeEntry> = emptyList(),
        var reminders: MutableMap<String, List<Int>> = LinkedHashMap(),
    )

    private const val FILE = "portal_state.json"
    private val lock = Any()
    private lateinit var app: Context
    private var ready = false
    private var state = State()

    fun init(context: Context) {
        synchronized(lock) {
            if (ready) return
            app = context.applicationContext
            state = loadFile()
            ready = true
        }
    }

    fun key(courseId: String, page: Page): String = "$courseId|${page.name}"

    fun machine(): MachineState = synchronized(lock) { state.machine }

    fun setMachine(m: MachineState) = synchronized(lock) {
        state.machine = m
        saveLocked()
    }

    fun courses(): List<CourseRef> = synchronized(lock) { state.courses }

    fun setCourses(courses: List<CourseRef>) = synchronized(lock) {
        state.courses = courses
        saveLocked()
    }

    fun snapshot(courseId: String, page: Page): Snapshot? = synchronized(lock) { state.snapshots[key(courseId, page)] }

    fun putSnapshot(courseId: String, page: Page, records: List<PortalRecord>, pending: List<PortalRecord>) =
        synchronized(lock) {
            state.snapshots[key(courseId, page)] = Snapshot(records, pending)
            saveLocked()
        }

    fun putCheck(courseId: String, page: Page, info: CheckInfo) = synchronized(lock) {
        state.checks[key(courseId, page)] = info
        saveLocked()
    }

    fun check(courseId: String, page: Page): CheckInfo? = synchronized(lock) { state.checks[key(courseId, page)] }

    fun setLastKeepAlive(at: Long) = synchronized(lock) {
        state.lastKeepAliveAt = at
        saveLocked()
    }

    fun setLastSweep(at: Long) = synchronized(lock) {
        state.lastSweepAt = at
        state.lastSweepAttemptAt = at
        saveLocked()
    }

    fun setSweepAttempt(at: Long) = synchronized(lock) {
        state.lastSweepAttemptAt = at
        saveLocked()
    }

    fun addChanges(at: Long, texts: List<String>) = synchronized(lock) {
        val merged = (state.recentChanges + texts.map { ChangeEntry(at, it) }).takeLast(40)
        state.recentChanges = merged
        saveLocked()
    }

    fun snapshotAll(): Map<String, Snapshot> = synchronized(lock) { LinkedHashMap(state.snapshots) }

    fun checksAll(): Map<String, CheckInfo> = synchronized(lock) { LinkedHashMap(state.checks) }

    fun recentChanges(): List<ChangeEntry> = synchronized(lock) { state.recentChanges }

    fun reminders(): Map<String, List<Int>> = synchronized(lock) { LinkedHashMap(state.reminders) }

    fun setReminders(map: Map<String, List<Int>>) = synchronized(lock) {
        state.reminders = LinkedHashMap(map)
        saveLocked()
    }

    fun lastKeepAliveAt(): Long = synchronized(lock) { state.lastKeepAliveAt }

    fun lastSweepAt(): Long = synchronized(lock) { state.lastSweepAt }

    fun lastSweepAttemptAt(): Long = synchronized(lock) { state.lastSweepAttemptAt }

    /** Forget everything learned from the portal (called when the user logs out). */
    fun clearData() = synchronized(lock) {
        val keepAlive = state.lastKeepAliveAt
        state = State(machine = MachineState(health = Health.CONNECTED), lastKeepAliveAt = keepAlive)
        saveLocked()
    }

    private fun file(): File = File(app.filesDir, FILE)

    private fun loadFile(): State {
        return try {
            val f = File(app.filesDir, FILE)
            if (!f.exists()) return State()
            val root = JSONObject(f.readText(Charsets.UTF_8))
            val s = State()
            root.optJSONObject("machine")?.let { s.machine = parseMachine(it) }
            root.optJSONArray("courses")?.let { arr ->
                s.courses = (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val id = o.optString("id")
                    val name = o.optString("name")
                    if (id.isEmpty()) null else CourseRef(id, name)
                }
            }
            root.optJSONObject("snapshots")?.let { snaps ->
                for (k in snaps.keys()) {
                    val o = snaps.optJSONObject(k) ?: continue
                    s.snapshots[k] = Snapshot(
                        records = parseRecords(o.optJSONArray("records")),
                        pending = parseRecords(o.optJSONArray("pending")),
                    )
                }
            }
            root.optJSONObject("checks")?.let { checks ->
                for (k in checks.keys()) {
                    val o = checks.optJSONObject(k) ?: continue
                    s.checks[k] = CheckInfo(o.optLong("at"), o.optString("state"), o.optString("detail"))
                }
            }
            s.lastKeepAliveAt = root.optLong("lastKeepAliveAt", 0L)
            s.lastSweepAt = root.optLong("lastSweepAt", 0L)
            s.lastSweepAttemptAt = root.optLong("lastSweepAttemptAt", 0L)
            root.optJSONArray("recentChanges")?.let { arr ->
                s.recentChanges = (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    ChangeEntry(o.optLong("at"), o.optString("text"))
                }
            }
            root.optJSONObject("reminders")?.let { rem ->
                for (k in rem.keys()) {
                    val arr = rem.optJSONArray(k) ?: continue
                    s.reminders[k] = (0 until arr.length()).map { i -> arr.optInt(i) }
                }
            }
            s
        } catch (e: Exception) {
            State()
        }
    }

    private fun saveLocked() {
        try {
            val root = JSONObject()
            root.put("machine", machineToJson(state.machine))
            root.put("courses", JSONArray().apply {
                state.courses.forEach { c ->
                    put(JSONObject().put("id", c.id).put("name", c.name))
                }
            })
            root.put("snapshots", JSONObject().apply {
                state.snapshots.forEach { (k, snap) ->
                    put(k, JSONObject().put("records", recordsToJson(snap.records)).put("pending", recordsToJson(snap.pending)))
                }
            })
            root.put("checks", JSONObject().apply {
                state.checks.forEach { (k, c) ->
                    put(k, JSONObject().put("at", c.at).put("state", c.state).put("detail", c.detail))
                }
            })
            root.put("lastKeepAliveAt", state.lastKeepAliveAt)
            root.put("lastSweepAt", state.lastSweepAt)
            root.put("lastSweepAttemptAt", state.lastSweepAttemptAt)
            root.put("recentChanges", JSONArray().apply {
                state.recentChanges.forEach { put(JSONObject().put("at", it.at).put("text", it.text)) }
            })
            root.put("reminders", JSONObject().apply {
                state.reminders.forEach { (k, stages) ->
                    put(k, JSONArray().apply { stages.forEach { put(it) } })
                }
            })
            val tmp = File(app.filesDir, "$FILE.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(File(app.filesDir, FILE))) {
                File(app.filesDir, FILE).writeText(root.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        } catch (e: Exception) {
            // Keep the in-memory state even if writing fails.
        }
    }

    private fun machineToJson(m: MachineState): JSONObject = JSONObject()
        .put("health", m.health.name)
        .put("consecutiveFailures", m.consecutiveFailures)
        .put("consecutiveUnexpectedSweeps", m.consecutiveUnexpectedSweeps)
        .put("backoffMs", m.backoffMs)
        .put("expiredNotified", m.expiredNotified)
        .put("pauseReason", m.pauseReason ?: JSONObject.NULL)
        .put("retriedNoCourse", m.retriedNoCourse)
        .put("lastError", m.lastError ?: JSONObject.NULL)

    private fun parseMachine(o: JSONObject): MachineState = MachineState(
        health = runCatching { Health.valueOf(o.optString("health", "CONNECTED")) }.getOrDefault(Health.CONNECTED),
        consecutiveFailures = o.optInt("consecutiveFailures", 0),
        consecutiveUnexpectedSweeps = o.optInt("consecutiveUnexpectedSweeps", 0),
        backoffMs = o.optLong("backoffMs", 0L),
        expiredNotified = o.optBoolean("expiredNotified", false),
        pauseReason = o.optString("pauseReason").takeIf { it.isNotEmpty() && it != "null" },
        retriedNoCourse = o.optBoolean("retriedNoCourse", false),
        lastError = o.optString("lastError").takeIf { it.isNotEmpty() && it != "null" },
    )

    private fun recordsToJson(records: List<PortalRecord>): JSONArray = JSONArray().apply {
        records.forEach { r ->
            val fields = JSONObject()
            r.fields.forEach { (k, v) -> fields.put(k, v) }
            put(JSONObject().put("key", r.key).put("kind", r.kind).put("fields", fields))
        }
    }

    private fun parseRecords(arr: JSONArray?): List<PortalRecord> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val f = o.optJSONObject("fields") ?: JSONObject()
            val fields = LinkedHashMap<String, String>()
            f.keys().forEach { k -> fields[k] = f.optString(k) }
            PortalRecord(o.optString("key"), o.optString("kind"), fields)
        }
    }
}
