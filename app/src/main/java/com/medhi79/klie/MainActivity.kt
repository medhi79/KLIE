package com.medhi79.klie

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import com.medhi79.klie.data.KlieDatabaseHelper
import com.medhi79.klie.ml.MiniMindOnnxEngine
import com.medhi79.klie.ui.KlieApp

class MainActivity : ComponentActivity() {
    private lateinit var dbHelper: KlieDatabaseHelper
    private lateinit var onnxEngine: MiniMindOnnxEngine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dbHelper = KlieDatabaseHelper(this)
        onnxEngine = MiniMindOnnxEngine(this)
        setContent {
            MaterialTheme {
                Surface { KlieApp(dbHelper = dbHelper, onnxEngine = onnxEngine) }
            }
        }
    }

    override fun onDestroy() {
        onnxEngine.close()
        super.onDestroy()
    }
}
