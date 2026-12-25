package com.swordfish.lemuroid.app.shared.game

import android.app.Activity
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.shared.main.GameLaunchTaskHandler
import com.swordfish.lemuroid.common.displayToast
import com.swordfish.lemuroid.lib.core.CoresSelection
import com.swordfish.lemuroid.lib.library.GameSystem
import com.swordfish.lemuroid.lib.library.db.entity.Game
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GameLauncher(
    private val coresSelection: CoresSelection,
    private val gameLaunchTaskHandler: GameLaunchTaskHandler,
) {
    private val launching = AtomicBoolean(false)

    @OptIn(DelicateCoroutinesApi::class)
    fun launchGameAsync(
        activity: Activity,
        game: Game,
        loadSave: Boolean,
        leanback: Boolean,
    ): Boolean {
        if (!launching.compareAndSet(false, true)) {
            return false
        }

        GlobalScope.launch {
            try {
                val appContext = activity.applicationContext
                if (!GameProcessLock.closeRunningGame(appContext)) {
                    withContext(Dispatchers.Main) {
                        if (!activity.isFinishing) {
                            activity.displayToast(R.string.game_process_another_game_running)
                        }
                        if (activity is ExternalGameLauncherActivity) {
                            activity.finish()
                        }
                    }
                    return@launch
                }

                val system = GameSystem.findById(game.systemId)
                // A game can have its own core ("Only this game" in its core options).
                val coreConfig = coresSelection.getCoreConfigForGame(system, game.id)
                gameLaunchTaskHandler.handleGameStart(appContext)
                withContext(Dispatchers.Main) {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        BaseGameActivity.launchGame(activity, coreConfig, game, loadSave, leanback)
                    }
                }
            } finally {
                launching.set(false)
            }
        }

        return true
    }
}
