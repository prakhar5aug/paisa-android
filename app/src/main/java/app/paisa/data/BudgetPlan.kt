package app.paisa.data

import app.paisa.budget.Bucket
import app.paisa.budget.Split
import org.json.JSONArray
import org.json.JSONObject

/** The 50-30-20 plan's settings: incomes, bucket labels, each line's bucket and share, and hand-set lines. */
private const val PLAN_INCOME = "plan_income"
private const val PARTNER_INCOME = "partner_income"
private const val RENTAL_INCOME = "rental_income"
private const val BUCKET_LABELS = "bucket_labels"
private const val LINE_PRESETS = "line_presets"
private const val LOCKED = "budget_locked"

private fun PlanStore.paise(key: String): Long? = setting(key)?.toLongOrNull()
private fun PlanStore.setPaise(key: String, v: Long?) = if (v == null || v <= 0) clearSetting(key) else setSetting(key, v.toString())

/** The income all splits are worked out from, as typed (null until typed). */
fun PlanStore.planIncome(): Long? = paise(PLAN_INCOME)
fun PlanStore.setPlanIncome(v: Long?) = setPaise(PLAN_INCOME, v)
fun PlanStore.partnerIncome(): Long = paise(PARTNER_INCOME) ?: 0
fun PlanStore.setPartnerIncome(v: Long?) = setPaise(PARTNER_INCOME, v)
fun PlanStore.rentalIncome(): Long = paise(RENTAL_INCOME) ?: 0
fun PlanStore.setRentalIncome(v: Long?) = setPaise(RENTAL_INCOME, v)

fun PlanStore.bucketLabels(): Map<Bucket, String> = runCatching {
    val o = JSONObject(setting(BUCKET_LABELS) ?: "{}")
    Bucket.entries.associateWith { o.optString(it.name).ifBlank { it.label } }
}.getOrDefault(Bucket.entries.associateWith { it.label })

fun PlanStore.setBucketLabels(labels: Map<Bucket, String>) =
    setSetting(BUCKET_LABELS, JSONObject().apply { labels.forEach { (b, l) -> if (l.isNotBlank() && l != b.label) put(b.name, l.trim()) } }.toString())

/** Each line's bucket and share: the built-in presets with the user's changes on top. */
fun PlanStore.linePresets(): List<Split.Preset> = runCatching {
    val a = JSONArray(setting(LINE_PRESETS) ?: return Split.PRESETS)
    (0 until a.length()).map { i -> a.getJSONObject(i).let { Split.Preset(it.getString("line"), Bucket.valueOf(it.getString("bucket")), it.getDouble("pct")) } }
}.getOrDefault(Split.PRESETS)

fun PlanStore.setLinePresets(list: List<Split.Preset>?) = if (list == null) clearSetting(LINE_PRESETS) else setSetting(LINE_PRESETS, JSONArray().apply {
    list.forEach { put(JSONObject().put("line", it.line).put("bucket", it.bucket.name).put("pct", it.pct)) }
}.toString())

/**
 * Lines the user set by hand: Fill the rest leaves them as they are. Budgets saved before locks existed were
 * all typed by hand, so until locks are first saved every saved line counts as locked.
 */
fun PlanStore.lockedLines(): Set<String> = runCatching {
    val a = JSONArray(setting(LOCKED) ?: return budgets().map { it.major }.toSet()); (0 until a.length()).map { a.getString(it) }.toSet()
}.getOrDefault(emptySet())

fun PlanStore.setLockedLines(lines: Set<String>) = setSetting(LOCKED, JSONArray(lines.toList()).toString())
