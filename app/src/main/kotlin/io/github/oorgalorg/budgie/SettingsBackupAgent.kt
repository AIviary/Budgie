package io.github.oorgalorg.budgie

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.os.ParcelFileDescriptor

/**
 * Prepares the allowed settings file before Auto Backup.
 * Restores that file after Android copies it back. Key-value backup stays unused.
 */
class SettingsBackupAgent : BackupAgent() {
    override fun onFullBackup(data: FullBackupDataOutput) {
        SettingsBackup.prepare(this)
        super.onFullBackup(data)
    }

    override fun onRestoreFinished() {
        SettingsBackup.applyRestore(this)
    }

    override fun onBackup(
        oldState: ParcelFileDescriptor?,
        data: BackupDataOutput?,
        newState: ParcelFileDescriptor?,
    ) {
    }

    override fun onRestore(data: BackupDataInput?, appVersionCode: Int, newState: ParcelFileDescriptor?) {
    }
}
