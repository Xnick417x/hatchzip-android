package io.github.xnick417x.hatch.app

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import io.github.xnick417x.hatch.feature.browser.QuickExtract
import io.github.xnick417x.hatch.files.StorageAccess
import kotlinx.coroutines.launch

// The "Extract to ./<Archive name>/" entry in Android's Open with list: no screen, it starts the extraction and closes.
class QuickExtractActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Opened (a link in the data) or shared (a link in the stream extra).
        val uri = intent?.data ?: if (android.os.Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        if (uri == null) {
            finish()
            return
        }
        // In-place extraction needs All files access; without it, Hatch opens to ask for it.
        if (!StorageAccess.hasAllFilesAccess()) {
            Toast.makeText(this, getString(R.string.quick_extract_needs_access), Toast.LENGTH_LONG).show()
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
            return
        }
        lifecycleScope.launch {
            val message = when (val r = UriResolver.resolveForExtract(this@QuickExtractActivity, uri)) {
                is UriResolver.Resolved.Path -> started(r.path)
                // A private copy: its folder goes into Download, named after the archive.
                is UriResolver.Resolved.Copied -> started(r.path, android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS))
                is UriResolver.Resolved.Failed -> getString(R.string.app_open_failed)
            }
            Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private suspend fun started(path: String, outputParent: java.io.File? = null): String {
        val folder = QuickExtract.start(applicationContext, path, outputParent) ?: return getString(R.string.quick_extract_engine_missing)
        return getString(R.string.quick_extract_started, folder.substringAfterLast('/'))
    }
}
