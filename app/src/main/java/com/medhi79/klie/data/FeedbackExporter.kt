package com.medhi79.klie.data

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object FeedbackExporter {
    private const val REPO_ISSUES_URL = "https://github.com/medhi79/Learn-Karbi-Language/issues/new"

    fun buildFeedbackPayload(dbHelper: KlieDatabaseHelper, userNote: String): Pair<String, Int> {
        val arr = JSONArray()
        dbHelper.readableDatabase.rawQuery("SELECT english, karbi_verified, rejected_output, error_tag, updated_at FROM user_corrections ORDER BY updated_at DESC", null).use { c ->
            while (c.moveToNext()) {
                arr.put(JSONObject().apply {
                    put("english", c.getString(0))
                    put("karbi_verified", c.getString(1))
                    put("rejected_output", c.getString(2))
                    put("error_tag", c.getString(3))
                    put("updated_at", c.getLong(4))
                })
            }
        }
        val root = JSONObject().apply {
            put("app", "KLIE Karbi LL-Bot (Beta)")
            put("device", "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})")
            put("exported_at", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date()))
            put("user_note", userNote.trim())
            put("total_corrections", arr.length())
            put("corrections", arr)
        }
        return root.toString(2) to arr.length()
    }

    fun shareCorrectionsFile(context: Context, dbHelper: KlieDatabaseHelper, userNote: String) {
        val (jsonText, count) = buildFeedbackPayload(dbHelper, userNote)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val exportFile = File(context.filesDir, "karbi_corrections_$stamp.json")
        exportFile.writeText(jsonText, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", exportFile)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "KLIE Karbi Corrections ($count entries) - $stamp")
            putExtra(Intent.EXTRA_TEXT, "Attached are $count verified Hills Karbi (mjw) corrections.\n${userNote.trim()}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(sendIntent, "Send karbi_corrections.json via...").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun submitViaGitHubIssue(context: Context, dbHelper: KlieDatabaseHelper, userNote: String) {
        val (jsonText, count) = buildFeedbackPayload(dbHelper, userNote)
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("KLIE Karbi Corrections JSON", jsonText))
        val clipped = if (jsonText.length > 3200) jsonText.take(3200) + "\n... [Full JSON copied to clipboard]" else jsonText
        val title = Uri.encode("[Karbi Corrections] $count verified entries submitted from KLIE Beta")
        val body = Uri.encode("### User Feedback\n${userNote.ifBlank { "_None_" }}\n\n### karbi_corrections.json\n$clipped")
        Toast.makeText(context, "Full JSON copied to clipboard", Toast.LENGTH_SHORT).show()
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("$REPO_ISSUES_URL?title=$title&body=$body")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
