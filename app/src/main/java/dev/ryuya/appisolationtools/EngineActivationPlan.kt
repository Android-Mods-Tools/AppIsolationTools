package dev.ryuya.appisolationtools

/** 確認後に一度だけ実行し、終了時に必ず zygote を再開する。 */
internal object EngineActivationPlan {
    fun script(pid: Int): String {
        require(pid > 1)
        return """
            #!/system/bin/sh
            sleep 1
            trap 'setprop ctl.start zygote' EXIT
            setprop ctl.stop zygote || exit 1
            n=0
            while [ "${'$'}(getprop init.svc.zygote)" != stopped ]; do
              n=${'$'}((n+1)); [ "${'$'}n" -lt 50 ] || exit 2
              sleep 0.1
            done
            exe=${'$'}(readlink /proc/$pid/exe) || exit 3
            case "${'$'}exe" in
              '/data/adb/modules/onyxzygisk/bin/zygiskd64'|'/data/adb/modules/onyxzygisk/bin/zygiskd64 (deleted)') ;;
              *) exit 3 ;;
            esac
            kill -TERM $pid || exit 3
            n=0
            while [ -d /proc/$pid ]; do
              n=${'$'}((n+1)); [ "${'$'}n" -lt 30 ] || exit 4
              sleep 0.1
            done
        """.trimIndent() + "\n"
    }
}
