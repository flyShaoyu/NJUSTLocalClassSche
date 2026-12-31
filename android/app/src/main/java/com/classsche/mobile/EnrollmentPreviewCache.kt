package com.classsche.mobile

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Keep the last usable selection snapshot independent from the personal timetable. */
internal class EnrollmentPreviewCache(directory: File, account: String) {
  private val file = File(directory, "enrollment-preview-v1")
  private val owner = java.util.UUID.nameUUIDFromBytes(account.toByteArray()).toString()
  private val semester = Regex("""\d{4}-\d{4}-\d""")

  data class Snapshot(val term: String, val data: String, val updated: Long)

  fun save(term: String, data: String) {
    if (!semester.matches(term) || !valid(data)) return
    val temp = File.createTempFile("enrollment-", ".tmp", file.parentFile)
    try {
      temp.writeText(listOf(owner, term, System.currentTimeMillis(), data).joinToString("\n"))
      Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
      temp.delete()
    }
  }

  fun read(term: String): Snapshot? {
    if (!file.isFile || file.length() > 650_000) return null
    val lines = file.readText().split('\n', limit = 4)
    if (lines.size != 4 || lines[0] != owner || !semester.matches(lines[1])) return null
    if (term.isNotEmpty() && term != lines[1]) return null
    val updated = lines[2].toLongOrNull() ?: return null
    return if (valid(lines[3])) Snapshot(lines[1], lines[3], updated) else null
  }

  private fun valid(data: String) = data.length < 150_000 &&
    data.trim().startsWith("[") && data.trim().endsWith("]") && data.contains("\"courseName\"")

  fun clear() { file.delete() }
}
