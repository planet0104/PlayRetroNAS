package com.swordfish.lemuroid.lib.storage.smb

import android.content.Context

/**
 * Cover and preview reads share two connections. Opening a new connection for every probe left
 * many SMB sessions open, and the first home screen after a scan then stopped loading card images.
 */
object SmbUiSession {
    private var covers: SmbStorageProvider? = null
    private var media: SmbStorageProvider? = null

    @Synchronized
    fun covers(context: Context): SmbStorageProvider {
        return covers ?: SmbStorageProvider(context.applicationContext).also { covers = it }
    }

    @Synchronized
    fun media(context: Context): SmbStorageProvider {
        return media ?: SmbStorageProvider(context.applicationContext).also { media = it }
    }
}
