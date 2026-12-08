package com.medhi79.klie.data

import android.content.ClipData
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
    private const val FEEDBACK_EMAIL = "klie.app.feedback@zohomail.in"

    fun buildFeedbackPayload(dbHelper: KlieDatabaseHelper, userNote: String): Pair<String, Int> {
        val arr = JSONArray()
        dbHelper.readableDatabase.rawQuery(
            "SELECT english, karbi_verified, rejected_output, error_tag, updated_at FROM user_corrections ORDER BY updated_at DESC",
            null
        ).use { c ->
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
            put("app", "KLIE (Beta)")
            put("device", "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})")
            put("exported_at", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date()))
            put("user_note", userNote.trim())
            put("total_corrections", arr.length())
            put("corrections", arr)
        }
        return root.toString(2) to arr.length()
    }

    fun sendCorrectionsByEmail(context: Context, dbHelper: KlieDatabaseHelper, userNote: String) {
        val (jsonText, count) = buildFeedbackPayload(dbHelper, userNote)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "karbi_corrections_$stamp.json"
        val exportFile = File(context.filesDir, fileName)
        exportFile.writeText(jsonText, Charsets.UTF_8)

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", exportFile)
        val emailSelector = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:")
        }
        val emailIntent = Intent(Intent.ACTION_SEND).apply {
            putExtra(Intent.EXTRA_EMAIL, arrayOf(FEEDBACK_EMAIL))
            putExtra(Intent.EXTRA_SUBJECT, "KLIE Corrections ($count entries) - $stamp")
            putExtra(
                Intent.EXTRA_TEXT,
                "Attached are $count verified Hills Karbi (mjw) corrections from KLIE.\n\nUser Note:\n${userNote.ifBlank { "None" }}"
            )
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(fileName, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            selector = emailSelector
        }

        try {
            context.startActivity(
                Intent.createChooser(emailIntent, "Send corrections via Email")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
            Toast.makeText(context, "No email app found on this device.", Toast.LENGTH_LONG).show()
        }
    }
}
