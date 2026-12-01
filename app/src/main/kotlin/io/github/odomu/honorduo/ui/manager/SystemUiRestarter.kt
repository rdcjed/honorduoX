/*
 * Copyright (C) 2026 yixing233 and HyperDuo contributors
 * Copyright (C) 2026 odomu and HonorDuo contributors
 *
 * This file is part of HonorDuo, a fork of HyperDuo, released under the GNU
 * General Public License v3.0. See the LICENSE file at the repository root, or
 * <https://www.gnu.org/licenses/gpl-3.0.html>.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package io.github.odomu.honorduo.ui.manager

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.odomu.honorduo.model.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The process the module hooks, and therefore the one that has to come back for
 * a change to be visible at all. Killed by package name rather than by pid: the
 * shell that hosts it is named differently across versions, and `killall`
 * matches the process's own name.
 */


/**
 * The root shell's name, as shipped by Magisk, KernelSU and APatch alike.
 *
 * Not resolved from the PATH ourselves: if `su` is genuinely absent the
 * [ProcessBuilder] fails with the same message the shell would print, and that
 * message is what the user gets to see.
 */
private const val ROOT_SHELL = "su"

internal fun runRootCommand(command: String): String {
    val process = ProcessBuilder(ROOT_SHELL, "-c", command)
        .redirectErrorStream(true)
        .start()
    // Drain the merged pipe before waiting so a full pipe cannot block the command.
    val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
    val exit = process.waitFor()
    check(exit == 0) { output.ifBlank { "$ROOT_SHELL exited with code $exit" } }
    return output
}

/** Everything the restart sheet can be showing. */
internal sealed interface RestartState {
    /** Nothing asked yet, or the sheet was closed after a finished attempt. */
    data object Idle : RestartState

    /** A root prompt may be on screen; the command has not answered yet. */
    data object Running : RestartState

    /** The kill was accepted, which is as much as the shell can report. */
    data class Done(val widthError: String?) : RestartState

    /**
     * @param detail the shell's own words — a refusal code, or the `IOException`
     *   raised when there is no `su` at all. Kept raw because it is diagnostic
     *   text that would lose its meaning if it were translated.
     */
    data class Failed(val detail: String?) : RestartState
}

/**
 * Owns the one-shot "restart System UI" action.
 */
internal class SystemUiRestarter(private val smallestWidth: SmallestDisplayWidth) {

    var state: RestartState by mutableStateOf(RestartState.Idle)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun dispose() = scope.cancel()

    /**
     * Clears a finished attempt so the next opening starts from a blank sheet.
     * Ignored while running, which is the only state whose answer still matters.
     */
    fun reset() {
        if (state is RestartState.Running) return
        state = RestartState.Idle
    }

    /**
     * Kills System UI through the root shell. Re-entrant calls are ignored: the
     * button is disabled while running, but the kill is not something to issue
     * twice if it ever were reachable.
     */
    fun restart() {
        if (state is RestartState.Running) return
        state = RestartState.Running
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val widthError = runCatching { smallestWidth.reapplySaved() }.exceptionOrNull()
                    runRootCommand("killall ${Prefs.SYSTEMUI_PACKAGE}")
                    RestartState.Done(widthError?.let { it.message ?: it.javaClass.simpleName })
                }
            }
            state = result.fold(
                onSuccess = { it },
                onFailure = { RestartState.Failed(it.message?.takeIf(String::isNotBlank)) },
            )
        }
    }
}
