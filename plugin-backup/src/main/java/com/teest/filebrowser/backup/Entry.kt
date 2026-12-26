package com.teest.filebrowser.backup

import android.os.Bundle
import androidx.compose.runtime.Composable
import com.teest.filebrowser.kit.ComposeEntry
import com.teest.filebrowser.kit.Kit

class Entry : ComposeEntry() {
    @Composable override fun Content() { BackupApp() }

    /** Loaded by the app: plan the next runs (the system forgets jobs after an update). */
    override fun onAttached() {
        Backup.init(Kit.app)
        Backup.ensureScheduled()
    }

    /** The app's job service: `job` = task id, `stop` = finish early. Runs on a background thread. */
    override fun onRequest(extras: Bundle) {
        if (!extras.containsKey("job")) return
        val id = extras.getInt("job")
        if (extras.getBoolean("stop")) Backup.cancel(id) else Backup.runJob(id)
    }
}
