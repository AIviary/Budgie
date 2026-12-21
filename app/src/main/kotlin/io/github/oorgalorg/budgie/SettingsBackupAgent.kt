package io.github.oorgalorg.budgie

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Key-value backup of the allowed settings (see [SettingsBackup]). It runs in the app's own
 * process, also while the accessibility service is on. The state files hold the SHA-256 of the
 * last payload, so a backup with no change since then sends nothing.
 */
class SettingsBackupAgent : BackupAgent() {
    override fun onBackup(oldState: ParcelFileDescriptor?, data: BackupDataOutput, newState: ParcelFileDescriptor) {
        val payload = SettingsBackup.encode(Prefs.of(this).all, SettingsBackup.deviceModel(), SettingsBackup.coreCount())
        val digest = MessageDigest.getInstance("SHA-256").digest(payload)
        if (!digest.contentEquals(oldState?.let(::readState))) {
            data.writeEntityHeader(SettingsBackup.ENTITY_KEY, payload.size)
            data.writeEntityData(payload, payload.size)
        }
        // The descriptors belong to the backup system: write without closing them.
        FileOutputStream(newState.fileDescriptor).write(digest)
    }

    override fun onRestore(data: BackupDataInput, appVersionCode: Int, newState: ParcelFileDescriptor) {
        while (data.readNextHeader()) {
            if (data.key == SettingsBackup.ENTITY_KEY) {
                val bytes = ByteArray(data.dataSize)
                data.readEntityData(bytes, 0, bytes.size)
                SettingsBackup.applyRestore(Prefs.of(this), bytes, SettingsBackup.deviceModel(), SettingsBackup.coreCount())
            } else {
                data.skipEntityData()
            }
        }
    }

    /** The digest the last backup stored, or null (first backup, or a state file it can't read). */
    private fun readState(state: ParcelFileDescriptor): ByteArray? = try {
        val buf = ByteArray(STATE_BYTES)
        val stream = FileInputStream(state.fileDescriptor)
        var read = 0
        while (read < buf.size) {
            val n = stream.read(buf, read, buf.size - read)
            if (n < 0) break
            read += n
        }
        buf.takeIf { read == STATE_BYTES }
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val STATE_BYTES = 32
    }
}
