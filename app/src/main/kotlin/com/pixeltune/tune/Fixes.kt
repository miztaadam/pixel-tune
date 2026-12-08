package com.pixeltune.tune

import java.util.Locale

/** Shell commands for each fix. Pure, so they can be unit tested. */
object Fixes {

    const val WINDOW = "window_animation_scale"
    const val TRANSITION = "transition_animation_scale"
    const val ANIMATOR = "animator_duration_scale"
    const val PEAK = "peak_refresh_rate"
    const val MIN = "min_refresh_rate"

    fun setAnimations(scale: Float): String =
        listOf(WINDOW, TRANSITION, ANIMATOR).joinToString("; ") { "settings put global $it ${num(scale)}" }

    fun readAnimations(): String = listOf(WINDOW, TRANSITION, ANIMATOR).joinToString("; ") { "settings get global $it" }

    fun readRefresh(): String = "settings get system $PEAK; settings get system $MIN"

    fun alwaysMaxRefresh(hz: Float): String =
        "settings put system $PEAK ${num(hz)}; settings put system $MIN ${num(hz)}"

    /** Puts a setting back as it was; null means it was unset, so it is deleted. */
    fun restore(namespace: String, key: String, original: Float?): String =
        if (original == null) "settings delete $namespace $key" else "settings put $namespace $key ${num(original)}"

    /**
     * Runs the job Android normally runs overnight while charging: compiles apps with their usage
     * profiles. Makes the biggest difference in the days after a system update.
     */
    const val COMPILE_APPS = "cmd package bg-dexopt-job"

    /** Fallback where the background job can't be started from the shell. */
    const val COMPILE_APPS_FALLBACK = "cmd package compile -m speed-profile -a"

    /** How long the phone waits after optimizing before restarting, so a connected phone sees it finish. */
    const val FINISH_PAUSE_SECONDS = 8

    /**
     * The pause when aTuneup is timing apps afterwards: long enough for it to notice optimizing
     * has finished and cancel the phone's own finish with [cancelAfterwards], then do it itself.
     */
    const val FINISH_PAUSE_WHEN_TIMING = 20

    /** Stops the phone finishing up by itself after optimizing; aTuneup will do it instead. */
    fun cancelAfterwards(dir: String = WORK_DIR) = "rm -f $dir/after; echo cancelled"

    /** Where aTuneup keeps its files on the other phone. The shell user can write here. */
    const val WORK_DIR = "/data/local/tmp/pixeltune"

    /**
     * The script that optimizes apps on the other phone. It runs there in its own session, so it
     * carries on when this phone disconnects, and writes its progress to `status`:
     * `started <time> <pid>`, then `finished <time> <exit code>`. Afterwards it does what the
     * `after` file asks: turn off wireless debugging, restart, or nothing.
     */
    fun optimizeScript(dir: String = WORK_DIR, pauseSeconds: Int = FINISH_PAUSE_SECONDS): String = """
        |#!/system/bin/sh
        |# aTuneup: optimizes apps on this phone. Runs on its own once started.
        |trap '' HUP
        |D=$dir
        |echo "started $(date +%s) $$" > ${'$'}D/status
        |# Android 7 and newer have cmd; pm takes the same commands where it doesn't.
        |if command -v cmd >/dev/null 2>&1; then P="cmd package"; else P=pm; fi
        |out=$(${'$'}P bg-dexopt-job 2>&1); code=$?
        |case "${'$'}out" in
        |  *Failure*|*"Unknown command"*|*Exception*|*"Error:"*|*"not found"*)
        |    out=$(${'$'}P compile -m speed-profile -a 2>&1); code=$? ;;
        |esac
        |echo "${'$'}out" | tail -n 20 > ${'$'}D/optimize.log
        |echo "finished $(date +%s) ${'$'}code" >> ${'$'}D/status
        |# A short pause first, so a phone still connected sees it finish before the connection drops.
        |[ -f ${'$'}D/after ] && sleep $pauseSeconds
        |case "$(cat ${'$'}D/after 2>/dev/null)" in
        |  restart) rm -f ${'$'}D/after; $RESTART ;;
        |  off) rm -f ${'$'}D/after; $TURN_OFF_DEBUGGING ;;
        |  wifioff) rm -f ${'$'}D/after; $TURN_OFF_WIRELESS ;;
        |esac
        |""".trimMargin()

    /**
     * Writes the script to the other phone and starts it detached from this connection, with what
     * to do when it finishes already set, so unplugging at any point is safe. Prints `launched`
     * once it is on its way.
     */
    fun startOptimize(
        dir: String = WORK_DIR,
        afterwards: Afterwards = Afterwards.NOTHING,
        pauseSeconds: Int = FINISH_PAUSE_SECONDS,
        wirelessOnly: Boolean = false
    ): String {
        val run = "sh $dir/optimize.sh </dev/null >/dev/null 2>&1 &"
        val after = when (afterwards) {
            Afterwards.RESTART -> "echo restart > $dir/after; "
            Afterwards.TURN_OFF -> "echo ${offWord(wirelessOnly)} > $dir/after; "
            Afterwards.NOTHING -> ""
        }
        // A quoted heredoc writes the script as-is, with no tools beyond the shell itself.
        return "mkdir -p $dir; rm -f $dir/status $dir/after $dir/optimize.log; " + after +
            "cat > $dir/optimize.sh <<'PIXELTUNE_EOF'\n" + optimizeScript(dir, pauseSeconds).trimEnd() + "\nPIXELTUNE_EOF\n" +
            "if command -v setsid >/dev/null 2>&1; then setsid $run " +
            "elif command -v nohup >/dev/null 2>&1; then nohup $run " +
            "else $run fi; " +
            // Wait until the script has started (and ignores hang-ups) before this shell ends:
            // a phone tuning itself closes the connection fast enough to cut it off otherwise.
            "i=0; while [ ! -s $dir/status ] && [ ${'$'}i -lt 50 ]; do sleep 0.1 2>/dev/null || sleep 1; i=${'$'}((i+1)); done; " +
            "if [ -s $dir/status ]; then echo launched; else echo 'not started:'; ls $dir 2>&1; fi"
    }

    /**
     * Asks the running optimization to turn off debugging, or restart, when it finishes.
     * Prints `already` if it had finished before the request landed, so the caller does it itself.
     */
    fun whenOptimizeDone(afterwards: Afterwards, dir: String = WORK_DIR, wirelessOnly: Boolean = false): String {
        val word = when (afterwards) {
            Afterwards.RESTART -> "restart"
            Afterwards.TURN_OFF -> offWord(wirelessOnly)
            Afterwards.NOTHING -> return "rm -f $dir/after"
        }
        return "echo $word > $dir/after; grep -q '^finished' $dir/status 2>/dev/null && rm -f $dir/after && echo already"
    }

    /** Asks Android to free this much cache space, which clears every app's cache. */
    const val CLEAR_CACHES = "pm trim-caches 999G"

    /** Turns wireless and USB debugging off; the connection drops straight after. */
    const val TURN_OFF_DEBUGGING = "settings put global adb_wifi_enabled 0; settings put global adb_enabled 0"

    /**
     * Restarts, and turns debugging off as it goes: the restart is asked for first, in the
     * background, so turning debugging off (which ends this connection) can't stop it.
     */
    const val RESTART = "(svc power reboot || reboot) & sleep 1; $TURN_OFF_DEBUGGING"

    /**
     * Wireless debugging only: for tuning this phone itself, where USB debugging may be on for
     * reasons of the owner's own. A restart turns wireless debugging off anyway.
     */
    const val TURN_OFF_WIRELESS = "settings put global adb_wifi_enabled 0"

    /** Finishing up after the run: restart (which turns debugging off too), or just turn it off. */
    fun finish(restart: Boolean, wirelessOnly: Boolean = false): String = when {
        restart && wirelessOnly -> "(svc power reboot || reboot) & sleep 1; $TURN_OFF_WIRELESS"
        restart -> RESTART
        wirelessOnly -> TURN_OFF_WIRELESS
        else -> TURN_OFF_DEBUGGING
    }

    private fun offWord(wirelessOnly: Boolean) = if (wirelessOnly) "wifioff" else "off"

    private fun num(value: Float): String =
        if (value == value.toLong().toFloat()) String.format(Locale.ROOT, "%.1f", value)
        else String.format(Locale.ROOT, "%s", value)
}
