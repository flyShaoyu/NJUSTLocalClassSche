package com.classsche.mobile

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 评教提示独立于成绩红点，查看成绩不会清掉尚未展示的提示。 */
internal object ScoreEvaluationGuide {
  private const val ACTIVE = "required"
  private const val SHOWN = "shown"
  private val whitespace = Regex("[\\s\\u00a0]+")

  private fun preferences(context: Context) =
    context.getSharedPreferences("score_evaluation_guide", Context.MODE_PRIVATE)

  private fun courseKey(item: JSONObject) =
    listOf("semester", "courseCode", "courseName").joinToString("|") { item.optString(it).trim() }

  private fun requiresEvaluation(item: JSONObject) =
    item.optString("score").replace(whitespace, "") == "请评教"

  private fun records(array: JSONArray) = (0 until array.length()).mapNotNull { array.optJSONObject(it) }

  // 提醒依据校方原始返回，缓存和成绩变动通知依据合并后的记录。
  fun merge(previous: JSONArray, incoming: JSONArray): Pair<JSONArray, Set<String>> {
    val rows = records(incoming)
    val required = rows.filter(::requiresEvaluation).mapTo(mutableSetOf(), ::courseKey)
    if (required.isEmpty() || previous.length() == 0) return incoming to required
    val oldRows = records(previous).groupBy(::courseKey)
    val newRows = rows.groupBy(::courseKey)
    val merged = JSONArray()
    for (row in rows) {
      val key = courseKey(row)
      val candidates = oldRows[key].orEmpty()
      val current = newRows.getValue(key)
      val identifier = row.optString("scoreIdentifier")
      val old = when {
        !requiresEvaluation(row) || (row.optString("courseCode").isBlank() && row.optString("courseName").isBlank()) -> null
        current.size == 1 && candidates.size == 1 -> candidates.first()
        // 同一学期可能同时有正考和补考，成绩标识必须能唯一对应。
        current.count { it.optString("scoreIdentifier") == identifier } > 1 -> null
        else -> candidates.singleOrNull { it.optString("scoreIdentifier") == identifier }
      }
      if (old != null && old.optString("score").isNotBlank() && !requiresEvaluation(old)) {
        merged.put(JSONObject(old.toString()).put("index", row.optInt("index", merged.length() + 1)))
      } else {
        merged.put(row)
      }
    }
    return merged to required
  }

  @Synchronized
  fun saveScores(context: Context, file: File, previous: JSONArray, incoming: JSONArray): JSONArray {
    val prefs = preferences(context)
    val account = CredentialStore.username(context)
    val sameAccount = prefs.getString("account", account) == account
    val (scores, required) = merge(if (sameAccount) previous else JSONArray(), incoming)
    val cache = AtomicFile(file)
    val output = cache.startWrite()
    try {
      output.write(scores.toString().toByteArray(Charsets.UTF_8))
      cache.finishWrite(output)
    } catch (error: Exception) {
      cache.failWrite(output)
      throw error
    }
    val shown = if (sameAccount) {
      prefs.getStringSet(SHOWN, null).orEmpty().intersect(required)
    } else emptySet()
    prefs.edit().putString("account", account).putStringSet(ACTIVE, required).putStringSet(SHOWN, shown).apply()
    return scores
  }

  @Synchronized
  fun consume(context: Context): Int {
    val prefs = preferences(context)
    if (prefs.getString("account", null) != CredentialStore.username(context)) return 0
    val required = prefs.getStringSet(ACTIVE, null).orEmpty()
    val count = (required - prefs.getStringSet(SHOWN, null).orEmpty()).size
    if (count > 0) prefs.edit().putStringSet(SHOWN, required).apply()
    return count
  }
}
