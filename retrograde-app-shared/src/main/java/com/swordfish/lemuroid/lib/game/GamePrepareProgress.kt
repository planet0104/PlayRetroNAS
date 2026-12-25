package com.swordfish.lemuroid.lib.game

/** Bytes copied while a game is prepared. The loader listens only for the game it is starting. */
object GamePrepareProgress {
    fun interface Listener {
        fun onProgress(
            bytesDone: Long,
            bytesTotal: Long,
        )
    }

    @Volatile
    private var listener: Listener? = null

    fun bind(listener: Listener?) {
        this.listener = listener
    }

    fun report(
        bytesDone: Long,
        bytesTotal: Long,
    ) {
        listener?.onProgress(bytesDone, bytesTotal)
    }
}
