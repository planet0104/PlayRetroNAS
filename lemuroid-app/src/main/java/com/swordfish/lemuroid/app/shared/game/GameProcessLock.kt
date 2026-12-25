package com.swordfish.lemuroid.app.shared.game

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Process
import timber.log.Timber
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

object GameProcessLock {
    private const val LOCK_FILE_NAME = "game_process.lock"
    const val ACTION_CLOSE_RUNNING_GAME = "com.swordfish.lemuroid.action.CLOSE_RUNNING_GAME"

    @Volatile
    private var channel: FileChannel? = null

    @Volatile
    private var lock: FileLock? = null

    fun acquire(appContext: Context) {
        if (lock != null) return
        val lockFile = File(appContext.filesDir, LOCK_FILE_NAME)
        channel = RandomAccessFile(lockFile, "rw").channel
        lock = channel?.tryLock()
        if (lock != null) {
            val pid = Process.myPid().toString().toByteArray()
            channel?.truncate(0)
            channel?.position(0)
            channel?.write(ByteBuffer.wrap(pid))
            channel?.force(true)
        }
    }

    fun isHeldByAnotherProcess(appContext: Context): Boolean {
        val lockFile = File(appContext.filesDir, LOCK_FILE_NAME)
        RandomAccessFile(lockFile, "rw").channel.use { ch ->
            val testLock = ch.tryLock()
            return if (testLock != null) {
                testLock.release()
                false
            } else {
                true
            }
        }
    }

    fun requestCloseRunningGame(appContext: Context) {
        appContext.sendBroadcast(
            Intent(ACTION_CLOSE_RUNNING_GAME).setPackage(appContext.packageName),
        )
    }

    /**
     * Closes a game that is still running, first by asking it to save and exit, then by stopping its process.
     * Returns true when no other game process is left.
     */
    suspend fun closeRunningGame(appContext: Context): Boolean {
        if (!isHeldByAnotherProcess(appContext)) return true

        requestCloseRunningGame(appContext)
        if (waitUntilReleased(appContext, GRACEFUL_CLOSE_TIMEOUT_MS)) return true

        killRunningGameProcess(appContext)
        return waitUntilReleased(appContext, KILL_TIMEOUT_MS)
    }

    private suspend fun waitUntilReleased(
        appContext: Context,
        timeoutMs: Long,
    ): Boolean {
        return withTimeoutOrNull(timeoutMs) {
            while (isHeldByAnotherProcess(appContext)) {
                delay(POLL_MS)
            }
            true
        } == true
    }

    private fun killRunningGameProcess(appContext: Context) {
        val pid = findGameProcessPid(appContext) ?: return
        if (pid == Process.myPid()) return
        Timber.i("Stopping leftover game process pid=%s", pid)
        Process.killProcess(pid)
    }

    private fun findGameProcessPid(appContext: Context): Int? {
        val expected = appContext.packageName + ":game"
        val activityManager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        activityManager.runningAppProcesses
            ?.firstOrNull { it.processName == expected }
            ?.pid
            ?.let { return it }

        val stored = readStoredPid(appContext) ?: return null
        return stored.takeIf { processName(it) == expected }
    }

    private fun readStoredPid(appContext: Context): Int? {
        val lockFile = File(appContext.filesDir, LOCK_FILE_NAME)
        if (!lockFile.exists()) return null
        return runCatching { lockFile.readText().trim().toIntOrNull() }.getOrNull()
    }

    private fun processName(pid: Int): String? {
        return runCatching {
            File("/proc/$pid/cmdline")
                .readBytes()
                .toString(Charsets.UTF_8)
                .trim('\u0000', ' ', '\n')
        }.getOrNull()
    }

    private const val GRACEFUL_CLOSE_TIMEOUT_MS = 4000L
    private const val KILL_TIMEOUT_MS = 2000L
    private const val POLL_MS = 100L
}
